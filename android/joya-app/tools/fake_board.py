#!/usr/bin/env python3
"""A pretend badge or bike for trying the app without a board.

Same /api/state and /api/set as arduino/joya-badge and arduino/joya-tira.
    python3 fake_board.py bike 8080 "Joya Bike 03"
In the Android emulator the computer is the WiFi's gateway, so on port 80 the
app finds it by itself.
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, urlsplit

kind, port, name = sys.argv[1], int(sys.argv[2]), sys.argv[3]
state = {"name": name, "effect": 2, "pal": 6, "bri": 64, "speed": 100, "auto": 1, "power": 1, "map": 1}
if kind != "badge":
    state.update(leds=300, shape=1, join=1, ma=1000, max=300)
limits = {"effect": (0, 11), "pal": (0, 38), "bri": (1, 255), "speed": (25, 300), "leds": (1, 300),
          "shape": (0, 1), "ma": (100, 10000), "auto": (0, 1), "power": (0, 1), "map": (0, 1), "join": (0, 1)}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlsplit(self.path)
        if url.path not in ("/api/state", "/api/set"):
            self.send_response(302)
            self.send_header("Location", "http://4.3.2.1/")
            self.end_headers()
            return
        for key, value in parse_qsl(url.query) if url.path == "/api/set" else []:
            if key == "name":
                state["name"] = value[:20]
            elif key in state:
                low, high = limits[key]
                state[key] = min(high, max(low, int(value)))
                if key in ("effect", "pal"):
                    state["auto"] = 0
            print("set", key, value, flush=True)
        body = json.dumps(state).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    do_POST = do_GET

    def log_message(self, *args):
        pass


ThreadingHTTPServer(("", port), Handler).serve_forever()
