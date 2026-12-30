"""Runs OpenCode inside its box (see opencode.py). `python3 box.py models ID...` lists its models, once it knows these; with a model, it answers the prompt in stdin."""

import os
import socket
import subprocess
import sys
import threading
import time
import urllib.request

PORT = 3128  # The proxy of everything that runs in the box.
SERVER = "http://127.0.0.1:4096"
CONNECT_SECONDS = 10
LIST_TRIES = 6  # Some models are not offered everywhere, so it may never know them all.
OPENCODE = "/opencode"


def join(a, b):
    """Carries bytes both ways until one side ends."""
    def carry(source, target):
        try:
            while data := source.recv(65536):
                target.sendall(data)
        except OSError:
            pass
        for side in (a, b):
            try:
                side.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    back = threading.Thread(target=carry, args=(b, a), daemon=True)
    back.start()
    carry(a, b)
    back.join()
    a.close()
    b.close()


def leave(listener):
    """The box has no network, only the socket of the gateway's proxy."""
    while True:
        inside = listener.accept()[0]
        outside = socket.socket(socket.AF_UNIX)
        try:
            outside.connect("/run/out.sock")
        except OSError:
            inside.close()
            continue
        threading.Thread(target=join, args=(inside, outside), daemon=True).start()


def wait_for(is_ready):
    """OpenCode answers without the phone's tools if they are not connected yet."""
    limit = time.monotonic() + CONNECT_SECONDS
    while time.monotonic() < limit:
        if is_ready():
            return
        time.sleep(0.1)
    sys.exit(f"OpenCode is not ready: {is_ready.__name__}")


def is_up():
    try:
        urllib.request.build_opener(urllib.request.ProxyHandler({})).open(SERVER, timeout=1).close()
    except urllib.error.HTTPError:
        return True
    except OSError:
        return False
    return True


def has_phone():
    command = [OPENCODE, "mcp", "list", "--server", SERVER]
    listed = subprocess.run(command, stdin=subprocess.DEVNULL, capture_output=True, text=True).stdout
    return any("phone" in line and "connected" in line for line in listed.splitlines())


def main(model, *files):
    if os.environ.get("OPENCODE_WORK") != "on":  # Off, the box has no network but this proxy; on, it uses the server's own.
        threading.Thread(target=leave, args=(socket.create_server(("127.0.0.1", PORT)),), daemon=True).start()
    if model == "models":
        # At first it only knows the list that comes with it, while it gets the current one.
        for _ in range(LIST_TRIES):
            listed = subprocess.run([OPENCODE, "models", "--standalone"], stdin=subprocess.DEVNULL, capture_output=True, text=True).stdout
            if {f"opencode/{model}" for model in files} <= set(listed.split()):
                break
            time.sleep(1)
        print(listed)
        return 0
    subprocess.Popen([OPENCODE, "serve", "--hostname", "127.0.0.1", "--port", "4096"], stdin=subprocess.DEVNULL, stdout=sys.stderr)
    wait_for(is_up)
    wait_for(has_phone)
    attached = [part for file in files for part in ("--file", file)]
    return subprocess.call([OPENCODE, "run", "--server", SERVER, "--format", "json", "--model", f"opencode/{model}", *attached])


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:]))
