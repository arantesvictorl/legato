#!/usr/bin/env python3
"""A stand-in for an OpenAI-compatible speech API: every upload "transcribes" to one sentence."""
import json
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer

TEXT = sys.argv[2] if len(sys.argv) > 2 else "Olá, este é um teste do emulador."


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(length)
        print(f"POST {self.path} {length} bytes, wav={b'RIFF' in body}", flush=True)
        # A path ending in /empty/... hears nothing, as a real service does with silence.
        answer = json.dumps({"text": "" if "/empty/" in self.path else TEXT}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(answer)))
        self.end_headers()
        self.wfile.write(answer)


HTTPServer(("0.0.0.0", int(sys.argv[1])), Handler).serve_forever()
