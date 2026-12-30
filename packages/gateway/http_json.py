import json
from http.server import BaseHTTPRequestHandler

MAX_BODY = 30 * 1024 * 1024


class JsonHandler(BaseHTTPRequestHandler):
    timeout = 30

    def token(self):
        return self.headers.get("Authorization", "").removeprefix("Bearer ")

    def body(self):
        """The JSON object sent, or None after answering with an error."""
        try:
            size = int(self.headers.get("Content-Length", 0))
            if not 0 < size <= MAX_BODY:
                return self.reply(413, {"error": "bad size"})
            body = json.loads(self.rfile.read(size))
            if isinstance(body, dict):
                return body
        except ValueError:
            pass
        return self.reply(400, {"error": "bad request"})

    def reply(self, status, body=None):
        data = b"" if body is None else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
