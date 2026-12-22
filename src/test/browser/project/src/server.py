# A tiny recipe server
import json
from http.server import BaseHTTPRequestHandler, HTTPServer

RECIPES = [{"title": "Soup", "minutes": 30}, {"title": "Bread", "minutes": 180}]


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        # Every address answers with the same list
        body = json.dumps(RECIPES).encode()
        self.send_response(200)
        self.end_headers()
        self.wfile.write(body)


HTTPServer(("", 8000), Handler).serve_forever()
