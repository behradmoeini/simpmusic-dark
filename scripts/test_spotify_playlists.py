"""Offline tests for spotify_playlists.py: what a bad day may and may not do to the snapshot."""
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import spotify_playlists as sp  # noqa: E402

SPOTIFY = ["37i9dQZF1DXcBWIGoYBM5M"]
YOUTUBE = [f"PLchannelplaylist{n:04d}" for n in range(6)]


def entry(pid, tracks=50, **extra):
    return {"id": pid, "name": f"name {pid}", "artwork": None, "tracks": [{"title": f"{pid} {n}"} for n in range(tracks)], **extra}


def youtube_entry(pid, tracks=50):
    return entry(pid, tracks, channel="@gooshyar")


class SnapshotTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.out = Path(self.dir.name) / "snapshot.json"
        self.listing = [(pid, f"name {pid}", None) for pid in YOUTUBE]
        self.tracks = {}
        self.gone = set()
        self.write([entry(SPOTIFY[0])] + [youtube_entry(pid) for pid in YOUTUBE])

    def write(self, playlists):
        self.out.write_text(json.dumps({"updated": "then", "playlists": playlists}))

    def read_one(self, pid):
        if pid in self.gone:
            raise ValueError("gone")
        return entry(pid, self.tracks.get(pid, 50))

    def list_channel(self, _handle):
        if isinstance(self.listing, Exception):
            raise self.listing
        return list(self.listing)

    def run_script(self):
        with (
            mock.patch.object(sp, "SPOTIFY_PLAYLISTS", ["https://open.spotify.com/playlist/" + p for p in SPOTIFY]),
            mock.patch.object(sp, "read_spotify", lambda url: self.read_one(url.rsplit("/", 1)[-1])),
            mock.patch.object(sp, "read_youtube_playlist", lambda pid, name, cover=None: self.read_one(pid)),
            mock.patch.object(sp, "youtube_channel_playlists", self.list_channel),
            mock.patch.object(sys, "argv", ["x", str(self.out)]),
        ):
            code = sp.main()
        data = json.loads(self.out.read_text())
        return code, data["updated"], {p["id"]: p for p in data["playlists"]}

    def test_nothing_changed_writes_nothing(self):
        code, updated, _ = self.run_script()
        self.assertEqual((0, "then"), (code, updated))

    def test_a_change_is_written(self):
        self.tracks[YOUTUBE[0]] = 60
        code, updated, playlists = self.run_script()
        self.assertEqual(0, code)
        self.assertNotEqual("then", updated)
        self.assertEqual(60, len(playlists[YOUTUBE[0]]["tracks"]))

    def test_a_failed_listing_keeps_every_card_and_still_reads_them(self):
        self.listing = OSError("no")
        self.tracks[YOUTUBE[1]] = 70
        self.gone = {YOUTUBE[2]}
        _, _, playlists = self.run_script()
        self.assertEqual(set(SPOTIFY + YOUTUBE), set(playlists))
        self.assertEqual(70, len(playlists[YOUTUBE[1]]["tracks"]))
        self.assertEqual(50, len(playlists[YOUTUBE[2]]["tracks"]))

    def test_a_listing_cut_short_keeps_the_others(self):
        self.listing = self.listing[:1]
        _, _, playlists = self.run_script()
        self.assertEqual(set(SPOTIFY + YOUTUBE), set(playlists))

    def test_a_playlist_the_channel_removed_goes_away(self):
        self.listing = self.listing[1:]
        _, _, playlists = self.run_script()
        self.assertNotIn(YOUTUBE[0], playlists)

    def test_a_snapshot_from_before_the_channel_was_noted(self):
        self.write([entry(SPOTIFY[0])] + [entry(pid) for pid in YOUTUBE])
        self.listing = OSError("no")
        _, _, playlists = self.run_script()
        self.assertEqual(set(SPOTIFY + YOUTUBE), set(playlists))

    def test_a_one_track_read_is_believed_only_when_it_repeats(self):
        self.tracks[SPOTIFY[0]] = 1
        for _ in range(sp.SHORT_READS - 1):
            _, _, playlists = self.run_script()
            self.assertEqual(50, len(playlists[SPOTIFY[0]]["tracks"]))
        _, _, playlists = self.run_script()
        self.assertEqual(1, len(playlists[SPOTIFY[0]]["tracks"]))
        self.assertNotIn("shortReads", playlists[SPOTIFY[0]])

    def test_a_good_read_forgets_the_short_ones(self):
        self.tracks[SPOTIFY[0]] = 1
        self.run_script()
        self.tracks[SPOTIFY[0]] = 48
        _, _, playlists = self.run_script()
        self.assertEqual(48, len(playlists[SPOTIFY[0]]["tracks"]))
        self.assertNotIn("shortReads", playlists[SPOTIFY[0]])

    def test_nothing_read_and_nothing_known_fails(self):
        self.out.unlink()
        self.listing = OSError("no")
        self.gone = set(SPOTIFY)
        with self.assertRaises(FileNotFoundError):
            self.run_script()

    def test_ids_tell_the_two_sites_apart(self):
        self.assertFalse(sp.is_youtube(SPOTIFY[0]))
        self.assertTrue(sp.is_youtube("PLMUjZFHyrbUk5M8x7cPZ7yQ2w1"))


if __name__ == "__main__":
    unittest.main()
