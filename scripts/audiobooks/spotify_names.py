"""Which audiobooks and audiobook shows Spotify lists: names only, never audio, which is locked there.

Asked the way the app asks Spotify (SpotifyCatalog.kt): with the visitor's token of its web player, no
account. Unofficial, so a run in which Spotify does not answer goes on without it.
"""
import hashlib
import hmac
import json
import os
import re
import struct
import time
import urllib.parse
import urllib.request

UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
VALUES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "data", "spotify_web.json")
SITE = {"Origin": "https://open.spotify.com", "Referer": "https://open.spotify.com/"}


def ask(url, headers=None, body=None):
    request = urllib.request.Request(url, data=body, headers={"User-Agent": UA, **(headers or {})})
    with urllib.request.urlopen(request, timeout=30) as r:
        return json.load(r)


def one_time_code(numbers, seconds):
    key = "".join(str(b ^ (i % 33 + 9)) for i, b in enumerate(numbers)).encode()
    mac = hmac.new(key, struct.pack(">Q", seconds // 30), hashlib.sha1).digest()
    at = mac[-1] & 15
    return f"{(struct.unpack('>I', mac[at:at + 4])[0] & 0x7fffffff) % 1_000_000:06d}"


class Spotify:
    def __init__(self):
        with open(VALUES, encoding="utf-8") as f:
            self.web = json.load(f)
        secrets = ask(self.web["secretsUrl"]) or self.web["secrets"]
        version = max(secrets, key=int)
        code = one_time_code(secrets[version], int(ask("https://open.spotify.com/api/server-time", SITE)["serverTime"]))
        query = {"reason": "init", "productType": "web-player", "totp": code, "totpServer": code, "totpVer": version}
        access = ask("https://open.spotify.com/api/token?" + urllib.parse.urlencode(query), SITE)["accessToken"]
        sdk = {"device_brand": "unknown", "device_model": "unknown", "os": "windows", "os_version": "NT 10.0", "device_id": "0" * 32, "device_type": "computer"}
        wanted = {"client_data": {"client_version": self.web["clientVersion"], "client_id": "d8a5ed958d274c2e8ee717e6a4b0971d", "js_sdk_data": sdk}}
        granted = ask("https://clienttoken.spotify.com/v1/clienttoken", {"Accept": "application/json", "Content-Type": "application/json"}, json.dumps(wanted).encode())
        self.headers = {"Authorization": "Bearer " + access, "Client-Token": granted["granted_token"]["token"], "App-Platform": "WebPlayer"}

    def search(self, words, limit=30):
        variables = {"searchTerm": words, "offset": 0, "limit": limit, "numberOfTopResults": 5, "includeAudiobooks": True,
                     "includeArtistHasConcertsField": False, "includePreReleases": False, "includeLocalConcertsField": False, "includeAuthors": True}
        extensions = {"persistedQuery": {"version": 1, "sha256Hash": self.web["findHash"]}}
        query = {"operationName": "searchDesktop", "variables": json.dumps(variables), "extensions": json.dumps(extensions)}
        body = ask("https://api-partner.spotify.com/pathfinder/v1/query?" + urllib.parse.urlencode(query), self.headers)
        if not body.get("data"):
            raise RuntimeError(str(body)[:200])
        return parse(body)


def rows(found, key):
    for row in ((found.get(key) or {}).get("items") or []):
        data = row.get("data") or (row.get("item") or {}).get("data") or {}
        if data.get("name"):
            yield data


def parse(body):
    """{"books": [(title, author)], "shows": [(name, publisher)]} of a search's answer."""
    found = (body.get("data") or {}).get("searchV2") or {}
    books = []
    for data in rows(found, "audiobooks"):
        authors = data.get("authors") or data.get("authorsV2") or []
        if isinstance(authors, dict):
            authors = authors.get("items") or []
        names = [a.get("name") or ((a.get("data") or {}).get("name")) for a in authors]
        books.append((data["name"], ", ".join(n for n in names if n)))
    shows = [(d["name"], ((d.get("publisher") or {}).get("name")) or "") for d in rows(found, "podcasts")]
    return {"books": books, "shows": shows}


if __name__ == "__main__":
    import sys

    spotify = Spotify()
    for words in sys.argv[1:] or ["کتاب صوتی", "persian audiobook", "audiobook"]:
        print(words, json.dumps(spotify.search(words), ensure_ascii=False, indent=1)[:2600])
        time.sleep(2)
