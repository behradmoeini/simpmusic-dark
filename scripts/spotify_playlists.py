"""Daily snapshot of the playlists behind the app's chart cards.

Reads every source below and writes data/spotify_playlists.json: one entry per playlist with its
name and its songs in playlist order. Spotify playlists are read with spotapi (no login). A YouTube
channel stands for all of its public playlists, listed again every day, so a playlist the channel
adds later shows up by itself; their songs keep their video id, so the app plays them as they are.
Playlists that fail, or come back with a fraction of their songs, keep their previous snapshot, so one
bad day does not empty the cards. The file is written only when a playlist changed.

Farsichart (farsichart.com/music, /trending, /new) was asked for too, but it sits behind a
Cloudflare bot check that answers every scripted request with 403, so it is not read.

Usage: python scripts/spotify_playlists.py [output_path]
Tests (no network): python scripts/test_spotify_playlists.py
"""
import datetime
import json
import re
import sys
import urllib.request
from pathlib import Path

SPOTIFY_PLAYLISTS = [
    "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M",
    "https://open.spotify.com/playlist/5FN6Ego7eLX6zHuCMovIR2",
    "https://open.spotify.com/playlist/37i9dQZF1DWXRqgorJj26U",
    "https://open.spotify.com/playlist/37i9dQZF1EIhfXjUxAy73V",
]

YOUTUBE_CHANNELS = [
    "@gooshyar",
]

# The snapshot is downloaded by every phone and TV on each Home load: keep each playlist bounded.
MAX_TRACKS = 200

# A list of at least SHORT_FROM songs that comes back with less than SHORT_SHARE of them is not
# believed until it has done so SHORT_READS runs in a row.
SHORT_FROM = 10
SHORT_SHARE = 0.4
SHORT_READS = 4

DEFAULT_OUT = Path(__file__).resolve().parent.parent / "data" / "spotify_playlists.json"


# ---------- Spotify ----------


def spotify_track(item: dict) -> dict | None:
    data = (item.get("itemV2") or {}).get("data") or {}
    if not data.get("name"):
        return None
    artists = [a.get("profile", {}).get("name", "") for a in (data.get("artists") or {}).get("items", [])]
    sources = (((data.get("albumOfTrack") or {}).get("coverArt") or {}).get("sources")) or []
    return {
        "uri": data.get("uri"),
        "title": data["name"],
        "artists": [a for a in artists if a],
        "durationMs": (data.get("trackDuration") or {}).get("totalMilliseconds"),
        "artwork": _largest([sources]),
    }


def read_spotify(url: str) -> dict:
    from spotapi import PublicPlaylist

    pl = PublicPlaylist(url)
    head = pl.get_playlist_info(limit=1)["data"]["playlistV2"]
    tracks: list[dict] = []
    for page in pl.paginate_playlist():
        for item in page.get("items", []):
            track = spotify_track(item)
            if track:
                tracks.append(track)
    if len(tracks) > MAX_TRACKS:
        note_cut(head.get("name", ""), f"{len(tracks)}")
    return {"id": pl.playlist_id, "name": head.get("name", ""), "artwork": _largest(_walk(head.get("images") or {}, "sources")), "tracks": tracks[:MAX_TRACKS]}


# ---------- YouTube ----------

YT_HEADERS = {
    "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131 Safari/537.36",
    "Accept-Language": "en-US,en;q=0.9",
    "Cookie": "CONSENT=YES+1; SOCS=CAI",
}


def _get(url: str) -> str:
    return urllib.request.urlopen(urllib.request.Request(url, headers=YT_HEADERS), timeout=30).read().decode()


def _walk(node, key):
    if isinstance(node, dict):
        for k, v in node.items():
            if k == key:
                yield v
            yield from _walk(v, key)
    elif isinstance(node, list):
        for v in node:
            yield from _walk(v, key)


def _pages(url: str, limit: int = 20):
    """The page's first data, then every "load more" page after it, as the web page would load them."""
    html = _get(url)
    first = json.loads(re.search(r"var ytInitialData = (\{.*?\});</script>", html).group(1))
    version = re.search(r'"INNERTUBE_CLIENT_VERSION":"([^"]+)"', html).group(1)
    page, seen = first, set()
    yield page
    for _ in range(limit):
        # The list's own "load more" comes first; YouTube marks it either way depending on the page.
        tokens = [
            c["token"]
            for marker in ("continuationItemViewModel", "continuationItemRenderer")
            for r in _walk(page, marker)
            for c in _walk(r, "continuationCommand")
            if c.get("token") and c["token"] not in seen
        ]
        if not tokens:
            return
        seen.add(tokens[0])
        body = json.dumps(
            {"context": {"client": {"clientName": "WEB", "clientVersion": version, "hl": "en"}}, "continuation": tokens[0]}
        ).encode()
        req = urllib.request.Request(
            "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false",
            data=body,
            headers={**YT_HEADERS, "Content-Type": "application/json"},
        )
        page = json.loads(urllib.request.urlopen(req, timeout=30).read())
        yield page


def note_cut(name: str, total: str) -> None:
    print(f"note: {name!r} has {total} songs, only the first {MAX_TRACKS} are kept")


def _largest(source_lists) -> str | None:
    """The widest picture among the sources (unknown widths count as 0); None when there is none."""
    sources = [s for sources in source_lists for s in sources if s.get("url")]
    return max(sources, key=lambda s: s.get("width") or 0)["url"] if sources else None


def _lockups(page, content_type: str):
    for lockup in _walk(page, "lockupViewModel"):
        if lockup.get("contentType") == content_type and lockup.get("contentId"):
            yield lockup


def _title(lockup: dict) -> str:
    return ((lockup.get("metadata") or {}).get("lockupMetadataViewModel") or {}).get("title", {}).get("content", "")


def clean_youtube_name(name: str) -> str:
    """Gooshyar's names carry a trail of search tags ("... /2020/Top/Hits/Car/...") and the channel's own
    name; the card shows the name before them."""
    name = re.sub(r"\s*\[Gooshyar/گوشیار\]\s*", " ", name)
    name = re.split(r"\s+/|/(?=\S+/)|\s+\|\s+", name, maxsplit=1)[0]
    return re.sub(r"\s+", " ", name).strip(" /|")


def _seconds(text: str | None) -> int | None:
    if not text or not re.fullmatch(r"\d+(:\d{2}){1,2}", text):
        return None
    total = 0
    for part in text.split(":"):
        total = total * 60 + int(part)
    return total


def youtube_channel_playlists(handle: str) -> list[tuple[str, str, str | None]]:
    """(playlist id, name, cover) for every public playlist of the channel, in the channel's order."""
    found: dict[str, tuple[str, str, str | None]] = {}
    for page in _pages(f"https://www.youtube.com/{handle}/playlists"):
        for lockup in _lockups(page, "LOCKUP_CONTENT_TYPE_PLAYLIST"):
            cover = _largest(image.get("sources", []) for image in _walk(lockup.get("contentImage", {}), "image"))
            found.setdefault(lockup["contentId"], (lockup["contentId"], _title(lockup), cover))
    return list(found.values())


def read_youtube_playlist(playlist_id: str, name: str, cover: str | None = None) -> dict:
    tracks: list[dict] = []
    seen: set[str] = set()
    for page in _pages(f"https://www.youtube.com/playlist?list={playlist_id}"):
        for lockup in _lockups(page, "LOCKUP_CONTENT_TYPE_VIDEO"):
            video_id = lockup["contentId"]
            if video_id in seen:
                continue
            seen.add(video_id)
            meta = (lockup.get("metadata") or {}).get("lockupMetadataViewModel") or {}
            rows = (meta.get("metadata") or {}).get("contentMetadataViewModel", {}).get("metadataRows") or []
            parts = rows[0].get("metadataParts", []) if rows else []
            artist = parts[0].get("text", {}).get("content", "") if parts else ""
            artist = re.sub(r"\s+-\s+Topic$", "", artist)
            badge = next(_walk(lockup.get("contentImage", {}), "thumbnailBadgeViewModel"), {})
            seconds = _seconds(badge.get("text"))
            tracks.append(
                {
                    "videoId": video_id,
                    "title": _title(lockup),
                    "artists": [artist] if artist else [],
                    "durationMs": seconds * 1000 if seconds is not None else None,
                    "artwork": f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg",
                }
            )
        if len(tracks) >= MAX_TRACKS:
            note_cut(name, f"at least {len(tracks)}")
            break
    artwork = cover or (tracks[0]["artwork"] if tracks else None)
    return {"id": playlist_id, "name": clean_youtube_name(name), "artwork": artwork, "tracks": tracks[:MAX_TRACKS]}


# ---------- snapshot ----------


def warn(text: str) -> None:
    """Shown on the run's page: a run that kept old data is green, but it must not look like a good one."""
    print(f"::warning title=Playlists::{text}")


def is_youtube(playlist_id: str) -> bool:
    return not re.fullmatch(r"[0-9A-Za-z]{22}", playlist_id)


def channel_sources(handle: str, previous: dict[str, dict]) -> list[tuple[str, object]]:
    """The channel's playlists. When the listing fails or comes back with less than half of what the
    last snapshot has, the playlists it left out are asked for by their id, so they stay as long as
    they still exist."""
    known = {pid: p for pid, p in previous.items() if is_youtube(pid) and p.get("channel", handle) == handle}
    try:
        listed = youtube_channel_playlists(handle)
        print(f"{handle}: {len(listed)} playlists")
    except Exception as e:
        warn(f"{handle}: the listing failed ({type(e).__name__}: {e}); the known playlists are read one by one")
        listed = []
    if len(listed) * 2 < len(known):
        if listed:
            warn(f"{handle}: only {len(listed)} playlists listed, {len(known)} known; the others are read one by one")
        found = {pid for pid, _, _ in listed}
        listed += [(pid, p["name"], p.get("artwork")) for pid, p in known.items() if pid not in found]

    def reader(pid, name, cover):
        return lambda: {**read_youtube_playlist(pid, name, cover), "channel": handle}

    return [(pid, reader(pid, name, cover)) for pid, name, cover in listed]


def sources(previous: dict[str, dict]) -> list[tuple[str, object]]:
    """(playlist id, reader) in the order the cards are shown."""
    out: list[tuple[str, object]] = [(url.rsplit("/", 1)[-1], lambda url=url: read_spotify(url)) for url in SPOTIFY_PLAYLISTS]
    for handle in YOUTUBE_CHANNELS:
        out += channel_sources(handle, previous)
    return out


def settle(entry: dict, old: dict | None) -> dict:
    """The entry to keep: today's, unless it lost most of its songs since the last snapshot, which is
    far more often a page that was cut short than a playlist that shrank. A playlist that reads short
    SHORT_READS days in a row did shrink."""
    if old is None or len(old["tracks"]) < SHORT_FROM or len(entry["tracks"]) >= len(old["tracks"]) * SHORT_SHARE:
        return entry
    reads = old.get("shortReads", 0) + 1
    if reads >= SHORT_READS:
        return entry
    warn(f"{entry['id']}: {len(entry['tracks'])} tracks instead of {len(old['tracks'])}; the old list stays ({reads} of {SHORT_READS})")
    return {**old, "shortReads": reads}


def read_all(previous: dict[str, dict]) -> list[dict]:
    playlists = []
    for pid, read in sources(previous):
        old = previous.get(pid)
        try:
            entry = read()
            if not entry["tracks"]:
                raise ValueError("no tracks")
            print(f"{pid}: {entry['name']!r}, {len(entry['tracks'])} tracks")
            playlists.append(settle(entry, old))
        except Exception as e:  # keep yesterday's snapshot for this playlist
            warn(f"{pid}: failed ({type(e).__name__}: {e})" + ("; the old list stays" if old else ""))
            if old:
                playlists.append(old)
    return playlists


def main() -> int:
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_OUT
    before = json.loads(out.read_text(encoding="utf-8")).get("playlists", []) if out.exists() else []
    playlists = read_all({p["id"]: p for p in before})

    if not playlists:
        print("No playlist could be read; leaving the snapshot unchanged.", file=sys.stderr)
        return 1
    if playlists == before:
        # Not even the date: a commit a day that changes nothing else is half a megabyte of history.
        print("Nothing changed; leaving the snapshot as it is.")
        return 0

    snapshot = {
        "updated": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
        "playlists": playlists,
    }
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(snapshot, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
