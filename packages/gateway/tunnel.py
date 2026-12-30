"""A SOCKS5 proxy on loopback that goes out through the phone, to the devices the user approves there."""

import hmac
import ipaddress
import secrets
import select
import socketserver
import ssl
import threading

LIMIT = 256 * 1024
WAITING = (BlockingIOError, ssl.SSLWantReadError, ssl.SSLWantWriteError)


class Tunnel:
    def __init__(self, turn):
        self.turn = turn
        self.secret = secrets.token_hex(16)
        self.streams = {}
        self.server = Server(("127.0.0.1", 0), Handler)
        self.server.tunnel = self
        self.url = f"socks5h://phone:{self.secret}@127.0.0.1:{self.server.server_address[1]}"
        threading.Thread(target=self.server.serve_forever, args=(0.1,), daemon=True).start()

    def close(self):
        self.server.shutdown()
        self.server.server_close()

    def open(self, host, port, client):
        """Copies bytes between the client and the device until one closes. False if the phone did not connect."""
        stream_id = secrets.token_hex(8)
        done = threading.Event()
        self.streams[stream_id] = client, done
        result = self.turn.ask_phone("open_connection", {"host": host, "port": port, "stream": stream_id})
        if self.streams.pop(stream_id, None) or result["isError"]:
            return False
        done.wait()
        return True

    def attach(self, stream, phone):
        """`stream` was taken from `streams`; `phone` is the phone's connection to the gateway for it."""
        client, done = stream
        try:
            client.sendall(b"\x05\x00\x00\x01" + bytes(6))
            relay(phone, client, self.turn)
        except OSError:
            pass
        finally:
            done.set()


def relay(first, second, turn):
    """One thread for both directions, because a TLS socket must not be used from two."""
    ends = first, second
    waiting = {first: bytearray(), second: bytearray()}
    for end in ends:
        end.setblocking(False)
    while not turn.closed:
        moved = False
        for source, target in (ends, ends[::-1]):
            data = waiting[target]
            if len(data) < LIMIT:
                try:
                    received = source.recv(65536)
                    if not received:
                        target.settimeout(10)
                        return target.sendall(data)
                    data += received
                    moved = True
                except WAITING:
                    pass
            if data:
                try:
                    del data[:target.send(data[:65536])]
                    moved = True
                except WAITING:
                    pass
        if not moved:
            readers = [source for source, target in (ends, ends[::-1]) if len(waiting[target]) < LIMIT]
            select.select(readers, [end for end in ends if waiting[end]], [], 1)


class Server(socketserver.ThreadingTCPServer):
    daemon_threads = True

    def handle_error(self, *_):
        """A client that goes away is not news."""


class Handler(socketserver.StreamRequestHandler):
    rbufsize = 0
    timeout = 30

    def exactly(self, size):
        data = b""
        while len(data) < size:
            more = self.rfile.read(size - len(data))
            if not more:
                raise ConnectionError
            data += more
        return data

    def handle(self):
        tunnel = self.server.tunnel
        methods = self.exactly(self.exactly(2)[1])
        if 2 not in methods:
            return self.wfile.write(b"\x05\xff")
        self.wfile.write(b"\x05\x02")
        self.exactly(self.exactly(2)[1])
        password = self.exactly(self.exactly(1)[0])
        if not hmac.compare_digest(password, tunnel.secret.encode()):
            return self.wfile.write(b"\x01\x01")
        self.wfile.write(b"\x01\x00")
        _, command, _, kind = self.exactly(4)
        if kind == 3:
            host = self.exactly(self.exactly(1)[0]).decode("ascii")
        else:
            host = str(ipaddress.ip_address(self.exactly(4 if kind == 1 else 16)))
        port = int.from_bytes(self.exactly(2), "big")
        if command != 1 or not tunnel.open(host, port, self.connection):
            self.wfile.write(b"\x05\x05\x00\x01" + bytes(6))
