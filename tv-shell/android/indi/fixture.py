"""Loopback-only mock Stalker server for the disposable emulator."""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from time import sleep
from urllib.parse import parse_qs, urlsplit


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        q = parse_qs(urlsplit(self.path).query)
        action = q.get("action", [""])[0]
        authorized = self.headers.get("Authorization") == "Bearer fixture"
        if action == "get_genres" and not authorized:
            # Stock Stalker challenge is a text response with HTTP 200.
            body = b"Authorization failed. 75"
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=UTF-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        if action != "handshake" and not authorized:
            self.send_error(401)
            return
        if Path("slow").exists() and action in ("handshake","get_profile","get_genres","get_ordered_list"):
            sleep(8)  # Under the 9s read timeout. Four sequential calls exceed 30s.
        data = []
        if action == "handshake":
            data = dict(token="fixture", random="testing")
        elif action == "get_profile":
            if Path("stall").exists():
                sleep(35)
            data = dict(status=int(Path("reject").exists()))
        elif action == "get_genres":
            data = [dict(id=1,title="Sports")]
        elif action == "get_ordered_list" and q["type"] == ["itv"]:
            second = q["p"] == ["2"]
            if second:
                sleep(7)
            data = dict(total_items=5, data=[
                dict(id=i, number=i, tv_genre_id=1, cmd="http://127.0.0.1:18764/live",
                     name="India News" if i == 5 else f"Sports {i}")
                for i in ([5] if second else range(1,5))])
        body = json.dumps(dict(js=data)).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass  # The test intentionally cancels pending requests.


ThreadingHTTPServer(("127.0.0.1", 18764), Handler).serve_forever()
