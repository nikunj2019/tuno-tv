"""Loopback-only Stalker responses for emulator tests. No real streams or accounts."""
import json
import math
import re
import struct
import threading
import zlib
from functools import lru_cache
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from time import sleep, time
from urllib.parse import parse_qs, urlsplit

ORIGIN = "http://127.0.0.1:18764"
# Page one deliberately contains no Hindi News channels. The rail must derive
# its groups from get_genres, independently of the paginated live results.
LIVE = {
    11: ("HINDI NEWS", ["Savera Hindi", "Samay 24", "Udaan News", "Raahi Live",
                        "Metro Hindi", "Nayi Disha", "Nagar 24", "Samvad", "Naya Din"]),
    12: ("GUJARATI", ["Rang Gujarat", "Kutch Life", "Surat Now", "Aapnu Gujarat", "Lok Geet"]),
    13: ("ENGLISH NEWS", ["India News", "Morning Wire", "City Journal", "The Correspondent"]),
    14: ("SPORTS | CRICKET", ["India Cricket", "Pitchside", "Beyond the Oval", "The Wicket"]),
    15: ("HINDI CINEMA", ["India Cinema", "Gulab HD", "Bollywood Nights", "Indigo Films"]),
    16: ("ENGLISH USA", ["East Coast", "Lakeview", "Skyline USA", "American Trails"]),
    17: ("PUNJABI", ["Apna Punjab", "Chandigarh Live", "Golden Fields"]),
    18: ("TAMIL", ["Tamil One", "Chennai Coast", "Southern Sky"]),
    19: ("MARATHI", ["Maharashtra Today", "Mumbai Bay", "Raag Marathi"]),
    20: ("SPORTS | FOOTBALL", ["Match Room", "Stadium South", "Extra Time"]),
    21: ("MUSIC", ["India Beats", "Desi Radio", "Sunset Sessions"]),
    22: ("GUJARATI 24X7", ["Garba Nights", "Rang Manch", "Gujarat Express"]),
}
MOVIES = {
    71: ("HINDI MOVIES | LATEST", ["Monsoon Road", "Amber Sky", "Harbour Lights", "Nadi",
                                  "The Last Ferry", "Gulshan", "After Dawn", "Midnight Kite"]),
    72: ("HINDI DUB | SOUTH", ["Southern Lights", "Distant Rain", "Finding Blue"]),
    73: ("GUJARATI MOVIES", ["Kutch Diary", "Summer in Surat", "Saffron Fields"]),
    74: ("ENGLISH MOVIES", ["Wild Circuit", "Night Crossing", "Rooftop Season"]),
    75: ("PUNJABI MOVIES", ["The Golden Way", "First Harvest"]),
    76: ("DOCUMENTARY", ["Across India", "Rivers of Gujarat"]),
}
SERIES = {
    91: ("HINDI SERIES", ["Nine Letters", "From the Hills", "New Neighbours", "Yellow House"]),
    92: ("GUJARATI SERIES", ["Mango Season", "Across the Salt"]),
    93: ("ENGLISH SERIES", ["The Lens", "Second Draft", "Coast to Coast"]),
}
CATALOG = {"itv": LIVE, "vod": MOVIES, "series": SERIES}
# Enabled only during the single-group Home grid regression. Eight titles per
# page force a scoped lookup plus pagination even on the smaller TV viewport.
KIDS = ("KIDS MOVIES", [f"{a} {b}" for b in ("Kite", "Island", "Castle", "Fox", "Comet", "Pond")
                        for a in ("Silver", "Misty", "Ruby", "Magic", "Lucky", "Sunny", "Little", "Blue")])


def catalog(kind):
    if kind == "vod" and Path("kids-grid").exists():
        # Keep the same first All page so it cannot supply the test posters.
        rows = list(MOVIES.items())
        return dict(rows[:-2] + [(77, KIDS)] + rows[-2:])
    return CATALOG[kind]


PROGRAMS = ["The Morning Bulletin", "Inside the City", "World Report", "The Press Room",
            "At the Crease", "Matchday Live", "Evening Scorecard", "Innings Break",
            "New Releases", "Studio Stories", "The Directors", "A Night in Mumbai",
            "The Week Ahead", "Lakefront Living", "City Limits", "Around the World"]
SCOPED = threading.Event()
LOG_LOCK = threading.Lock()


def record(mode, event, channel):
    # Only test case labels and synthetic channel IDs go into the evidence.
    with LOG_LOCK, Path("mix.log").open("a") as log:
        print(mode, event, channel, file=log)


@lru_cache(maxsize=32)
def poster(seed):
    """Deterministic abstract PNG test patterns for artwork loading, no external assets."""
    def chunk(tag, body):
        return struct.pack(">I", len(body)) + tag + body + struct.pack(">I", zlib.crc32(tag + body))

    palettes = [
        (0x261949, 0xfa704c, 0xffdc87), (0x28315b, 0x4cbbbd, 0xfff7c0),
        (0x47214d, 0xff7790, 0xfde3c7), (0x14345a, 0x7393f4, 0xabe8ff),
        (0x6a2428, 0xef995e, 0xf8edba), (0x153830, 0x67c6a0, 0xf6edac),
    ]
    sky, horizon, sun = (n.to_bytes(3, "big") for n in palettes[seed % len(palettes)])
    w, h = 200, 300
    rows = bytearray()
    cx, cy = 48 + seed * 29 % 104, 90 + seed * 17 % 66
    ridges = [[145 + j*30 + int(24*math.sin((x+seed*40+j*100)/33) +
                                  10*math.cos((x+seed*12)/14)) for x in range(w)] for j in range(4)]
    hills = [bytes(int(c*m) for c in sky) for m in (1.7, 1.2, .85, .55)]
    for y in range(h):
        rows.append(0)
        tone = min(1., y/192)
        color = bytes(int(a*(1-tone) + b*tone) for a, b in zip(sky, horizon))
        for x in range(w):
            pixel = sun if (x-cx)**2 + (y-cy)**2 < 38**2 else color
            for ridge, ink in zip(ridges, hills):
                if y > ridge[x]:
                    pixel = ink
            rows.extend(pixel)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def listing(kind, category, term, page, bulk=False):
    entries = []
    for group, (_, names) in catalog(kind).items():
        for index, name in enumerate(names):
            uid = group * 100 + index
            item = dict(id=uid, name=name, category_id=group, cmd=f"{ORIGIN}/media/{uid}")
            if kind == "itv":
                item.update(tv_genre_id=group, number=len(entries)+101,
                            logo=f"{ORIGIN}/poster/{uid % 29}")
            else:
                seed = 29 + index if group == 77 else uid % 29
                item.update(screenshot_uri=f"{ORIGIN}/poster/{seed}", year=2026,
                            description="An original fixture for checking the catalog layout.")
                if kind == "series":
                    item.update(is_series=1, series=[1, 2, 3])
            entries.append(item)
    if kind == "itv":
        entries = entries[14:] + entries[:14]
    else:
        # Make the scoped movie title distinguishable from the All page.
        entries = entries[-4:] + entries[:-4]
    if category not in ("", "*", "0"):
        entries = [e for e in entries if str(e["category_id"]) == category]
        if kind == "itv" and category == "11":
            if Path("hold-sync").exists():
                Path("live-filter-used").touch()
            SCOPED.set()
        if kind == "vod" and category == "71":
            Path("movie-filter-used").touch()
    elif kind == "itv" and page > 1 and Path("hold-sync").exists():
        # Delay pages individually below the socket timeout, across multiple
        # pages, until the test has chosen the missing language group.
        SCOPED.wait(6)
    if term:
        entries = [e for e in entries if term.casefold() in e["name"].casefold()]
    if bulk:
        return dict(total_items=len(entries), data=entries)
    limit = 8 if kind == "vod" and category == "77" else 14
    start = (page-1)*limit
    return dict(total_items=len(entries), max_page_items=limit, data=entries[start:start+limit])


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlsplit(self.path)
        q = {k: v[0] for k, v in parse_qs(url.query).items()}
        if url.path == "/bars.mp4":
            mode = q.get("case")
            body = (Path(__file__).parent/"test-media"/"bars.mp4").read_bytes()
            if mode == "four-up":
                record(mode, "HTTP200", int(q["channel"]))
            elif mode == "vod":
                # The existing silent H.264 test pattern is exactly 35 seconds.
                # Support seekable byte ranges, including seeks after a reconnect.
                record(mode, "GET", int(q["channel"]))
                self.movie(body)
                return
            self.reply(body, "video/mp4")
            return
        if url.path.startswith("/poster/"):
            self.reply(poster(int(url.path.split("/")[-1])), "image/png")
            return
        action, kind = q.get("action"), q.get("type")
        authorized = self.headers.get("Authorization") == "Bearer fixture"
        if action == "get_genres" and not authorized:
            self.reply(b"Authorization failed. 75", "text/html; charset=UTF-8")
            return
        if action != "handshake" and not authorized:
            self.send_error(401)
            return
        if Path("slow").exists() and action in ("handshake", "get_profile", "get_genres", "get_ordered_list"):
            sleep(8)  # Four requests exceed the launch deadline, each below the socket timeout.
        data = []
        if action == "handshake":
            data = dict(token="fixture", random="testing")
        elif action == "get_profile":
            if Path("stall").exists():
                sleep(35)
            # No advertised connection count, including for the four-feed test.
            data = dict(status=int(Path("reject").exists()))
        elif action in ("get_genres", "get_categories") and kind in CATALOG:
            data = [dict(id=g, title=label, count=len(names), number=n+1)
                    for n, (g, (label, names)) in enumerate(catalog(kind).items())]
        elif action == "get_all_channels":
            if not Path("hold-sync").exists() or SCOPED.wait(6):
                data = listing("itv", "*", "", 1, bulk=True)
        elif action == "get_ordered_list" and kind in CATALOG:
            category = q.get("genre") if kind == "itv" else None
            if not category or category == "*":
                category = q.get("category", "*")
            data = listing(kind, category, q.get("search", ""), max(1, int(q.get("p", "1"))))
        elif action == "create_link":
            data = dict(cmd=f"{ORIGIN}/bars.mp4")
            mode = "vod" if kind == "vod" else "four-up" if Path("four-up").exists() else None
            if mode:
                channel = int(urlsplit(q["cmd"]).path.rsplit("/", 1)[1])
                record(mode, action, channel)
                data["cmd"] += f"?case={mode}&channel={channel}"
        elif action == "get_short_epg":
            idx = int(q["ch_id"]) % len(PROGRAMS)
            slot = int(time()) // 1800 * 1800
            data = [dict(name=PROGRAMS[(idx+i) % len(PROGRAMS)], start_timestamp=slot+i*1800,
                         stop_timestamp=slot+(i+1)*1800, duration=1800) for i in range(2)]
        self.reply(json.dumps(dict(js=data)).encode(), "application/json")

    def movie(self, body):
        size = len(body)
        value = self.headers.get("Range")
        if value is None:
            self.reply(body, "video/mp4", extra={"Accept-Ranges": "bytes"})
            return
        match = re.fullmatch(r"bytes=(\d+)-(\d*)", value)
        if match:
            start = int(match[1])
            end = min(size - 1, int(match[2] or size - 1))
            if start <= end:
                self.reply(body[start:end+1], "video/mp4", 206, {
                    "Accept-Ranges": "bytes",
                    "Content-Range": f"bytes {start}-{end}/{size}",
                })
                return
        self.reply(b"", "video/mp4", 416, {"Content-Range": f"bytes */{size}"})

    def reply(self, body, mime, status=200, extra=None):
        try:
            self.send_response(status)
            for name, value in (extra or {}).items():
                self.send_header(name, value)
            self.send_header("Content-Type", mime)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass  # The test intentionally cancels pending requests.


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 18764), Handler).serve_forever()
