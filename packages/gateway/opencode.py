"""The free models of OpenCode, which only work in OpenCode itself, with its own tools. Whoever runs those models chooses the
commands, so each answer runs in a box (bubblewrap) that has neither the server's files nor its networks, and is then thrown away."""

import base64
import contextlib
import ipaddress
import json
import mimetypes
import os
import secrets
import shutil
import socket
import subprocess
import tempfile
import threading
import time
import urllib.request
from pathlib import Path

from box import PORT, join
from claude import INSTRUCTIONS, ON_SERVER, later, make_tool_server, parse, recent, stop
from provider import CALL_TIMEOUT, LimitError, Provider, ProviderError

CATALOG = "https://opencode.ai/zen/v1/models"
REFRESH_SECONDS = 600
LIST_SECONDS = 60
TURN_TIMEOUT = 1200
BOX_BYTES = 1_000_000_000
HEAD_BYTES = 65536
IN_BOX = (
    " Your shell and files are an empty box that is deleted after this answer. They are neither the phone nor the user's "
    "computer. Only the tools whose name starts with phone reach the phone."
)


class OpenCode(Provider):
    id = "opencode"
    name = "OpenCode"
    can_use_server = False
    is_free = True

    def __init__(self, folder, command=None, work=False):
        """`command` stands in for the box in the tests. `work` opens the real server to the model: only where nothing needs protecting."""
        self.folder = Path(folder).resolve()
        self.folder.mkdir(parents=True, exist_ok=True)
        self.command = command
        self.work = work
        self.data = self.folder / "data"  # What OpenCode keeps, only with its list of models.
        self.file = self.folder / "models.json"
        self.models, self.photos = {}, ()
        if self.file.exists():
            self.show(json.loads(self.file.read_text(encoding="utf-8")))
        self.saving = threading.Lock()
        self.turns = {}  # By the secret that its OpenCode sends.
        self.tool_server = make_tool_server(self)
        threading.Thread(target=self.tool_server.serve_forever, daemon=True).start()

    def close(self):
        self.tool_server.shutdown()
        self.tool_server.server_close()

    def show(self, listed):
        self.photos = tuple(model for model, of in listed.items() if of["photos"])
        self.models = {model: of["name"] for model, of in listed.items()}

    def watch(self):
        """Keeps the list of models as OpenCode has it now."""
        def refresh():
            while True:
                try:
                    self.refresh()
                except Exception as error:  # The last list stays.
                    print(f"Could not list the free models: {error!r}", flush=True)
                time.sleep(REFRESH_SECONDS)

        threading.Thread(target=refresh, daemon=True).start()

    def refresh(self):
        known = {model: of for model, of in catalog().items() if is_free_chat(of)}
        with tempfile.TemporaryDirectory(dir=self.folder, prefix="list-") as folder:
            data = Path(folder, "data")
            data.mkdir()
            with self.boxed(Path(folder), data, None) as command:
                listed = subprocess.run(
                    [*command, "models", *known], stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=LIST_SECONDS,
                )
            if listed.returncode:
                raise ProviderError(listed.stderr.strip() or "It does not list its models")
            found = {line.removeprefix("opencode/") for line in listed.stdout.split()}
            models = described({model: of for model, of in known.items() if model in found})
            if known and not models:
                raise ProviderError("It knows none of the free models")
            with self.saving:
                shutil.rmtree(self.data, ignore_errors=True)
                data.rename(self.data)
        self.file.write_text(json.dumps(models), encoding="utf-8")
        self.show(models)

    @contextlib.contextmanager
    def boxed(self, folder, data, secret):
        """The command that starts the box. `folder` is what it can read, `data` what it can write."""
        config = {"autoupdate": False, "share": "disabled"}
        if secret:
            url = f"http://127.0.0.1:{self.tool_server.server_port}/mcp" if self.work else "http://phone.invalid/mcp"
            config["mcp"] = {"phone": {
                "type": "remote", "url": url, "headers": {"Authorization": f"Bearer {secret}"},
                "oauth": False, "codemode": False, "protocol": "legacy", "timeout": (CALL_TIMEOUT + 10) * 1000,
            }}
        (folder / "opencode.json").write_text(json.dumps(config), encoding="utf-8")
        (folder / "AGENTS.md").write_text(INSTRUCTIONS + (ON_SERVER if self.work else IN_BOX), encoding="utf-8")
        (folder / "work").mkdir()
        (folder / "run").mkdir()
        with socket.socket(socket.AF_UNIX) as listener:
            listener.bind(str(folder / "run" / "out.sock"))
            listener.listen()
            threading.Thread(target=self.let_out, args=(listener,), daemon=True).start()
            try:
                yield self.command or (work_box(folder, data) if self.work else box(folder, data))
            finally:
                with contextlib.suppress(OSError):
                    listener.shutdown(socket.SHUT_RDWR)  # Wakes up its thread.

    def let_out(self, listener):
        while True:
            try:
                inside = listener.accept()[0]
            except OSError:
                return
            threading.Thread(target=forward, args=(inside, self.tool_server.server_port), daemon=True).start()

    def answer(self, turn, messages, state):
        model = turn.model or next(iter(self.models), None)
        if not model:
            raise ProviderError("There are no free models now")
        secret = secrets.token_hex(32)
        with tempfile.TemporaryDirectory(dir=self.folder, prefix="turn-") as name:
            folder, data = Path(name), Path(name, "data")
            with self.saving:
                shutil.copytree(self.data, data) if self.data.exists() else data.mkdir()
            self.turns[secret] = turn
            try:
                with self.boxed(folder, data, secret) as command:
                    text, files = prompt(messages, folder / "work")
                    return self.run(turn, [*command, model, *files], text), None
            finally:
                del self.turns[secret]

    def run(self, turn, command, text):
        with tempfile.TemporaryFile("w+", encoding="utf-8") as given, \
                tempfile.TemporaryFile("w+", encoding="utf-8", errors="replace") as errors:
            given.write(text)
            given.seek(0)
            try:
                process = subprocess.Popen(
                    command, stdin=given, stdout=subprocess.PIPE, stderr=errors, encoding="utf-8", start_new_session=True,
                )
            except OSError as error:
                raise ProviderError(str(error)) from error
            turn.on_close.append(lambda: stop(process))
            limit = later(TURN_TIMEOUT, process)
            try:
                if turn.closed:
                    stop(process)
                turn.listen(None, lambda: stop(process))
                reply, failed = read(turn, process.stdout)
            finally:
                turn.listen(None, None)
                stop(process)
                process.wait()
                process.stdout.close()
                limit.cancel()
            if turn.is_stopped and not turn.closed:
                return reply
            if failed.get("type") == "provider.free-limit":
                raise LimitError(failed.get("message", ""), (failed.get("retryAfterMs") or 0) // 1000)
            if failed or not reply or turn.closed:
                errors.seek(0)
                raise ProviderError(failed.get("message") or errors.read()[-2000:].strip() or "No answer")
            return reply


def read(turn, lines):
    """The text of the last step that has any, and the error if there was one."""
    reply, step, failed = "", None, {}
    for event in map(parse, lines):
        part = event.get("part") or {}
        if event.get("type") == "text" and part.get("text", "").strip():
            reply = f"{reply}\n\n{part['text']}" if step == part.get("messageID") else part["text"]
            step = part.get("messageID")
            turn.write(reply, is_new=True)
        elif event.get("type") == "error":
            failed = event.get("error") or {"message": "Unknown error"}
        elif event.get("type") == "step_finish":
            failed = {}  # It tried again and went on.
    return reply, failed


def is_free_chat(of):
    price = of.get("cost", {}).get("text", {})
    is_free = all(price.get(side, {}).get("price") == 0 for side in ("input", "output"))
    return is_free and of.get("type") == "chat"


def described(known):
    """The name of each model, and whether it sees photos. Those that do go first."""
    listed = {}
    for model, of in known.items():
        kinds = of.get("modalities", {}).get("input", [])
        name = of.get("name") or model
        listed[model] = {"name": name.removesuffix(" Free"), "photos": any(kind.startswith("image") for kind in kinds)}
    return dict(sorted(listed.items(), key=lambda item: not item[1]["photos"]))


def catalog():
    """What OpenCode publishes of its models, by id."""
    request = urllib.request.Request(CATALOG, headers={"User-Agent": "curl/8"})
    with urllib.request.urlopen(request, timeout=20) as response:
        return {model["id"]: model for model in json.load(response)["data"]}


def prompt(messages, folder):
    """The whole chat as text, and the names of its photos and documents, which it leaves in `folder`."""
    files, parts = [], []

    def text_of(message):
        attachment, note = message.get("attachment"), ""
        if attachment:
            data = base64.b64decode(attachment["data"])
            if attachment["type"].startswith("image/") or attachment["type"] == "application/pdf":
                file = f"file{len(files) + 1}{mimetypes.guess_extension(attachment['type']) or ''}"
                (folder / file).write_bytes(data)
                files.append(file)
                note = f"[Attached: {file}]\n"
            else:
                note = f"File {attachment['name']}:\n{data.decode('utf-8', 'replace')}\n"
        return note + (message["text"] or "(stopped by the user)")

    earlier = recent(messages[:-1])
    if earlier:
        parts = ["Earlier in this chat:", *(f"{message['role']}:\n{text_of(message)}" for message in earlier), "New message from the user:"]
    return "\n\n".join([*parts, text_of(messages[-1])]), files


def program():
    """Where OpenCode is, or None if it cannot run here."""
    found = shutil.which("opencode") or shutil.which("opencode", path=Path.home() / ".opencode/bin")
    return found if shutil.which("bwrap") else None


def box(folder, data):
    here = Path(__file__).resolve().parent
    config, proxy = "/home/.config/opencode", f"http://127.0.0.1:{PORT}"
    return [
        "bwrap", "--unshare-all", "--die-with-parent", "--new-session", "--clearenv",
        "--ro-bind", "/usr", "/usr", "--symlink", "usr/bin", "/bin", "--symlink", "usr/lib", "/lib",
        "--symlink", "usr/lib64", "/lib64", "--ro-bind", "/etc/ssl", "/etc/ssl", "--proc", "/proc", "--dev", "/dev",
        "--size", str(BOX_BYTES), "--tmpfs", "/tmp", "--size", str(BOX_BYTES), "--tmpfs", "/home",
        "--bind", str(data), "/home/.local/share/opencode", "--ro-bind", str(folder / "work"), "/home/work",
        "--ro-bind", str(folder / "opencode.json"), f"{config}/opencode.json",
        "--ro-bind", str(folder / "AGENTS.md"), f"{config}/AGENTS.md",
        "--ro-bind", str(folder / "run"), "/run", "--ro-bind", str(here / "box.py"), "/box.py",
        "--ro-bind", os.path.realpath(program() or "opencode"), "/opencode",
        "--setenv", "HOME", "/home", "--setenv", "PATH", "/usr/bin", "--setenv", "LANG", "C.UTF-8",
        "--setenv", "HTTP_PROXY", proxy, "--setenv", "HTTPS_PROXY", proxy, "--setenv", "NO_PROXY", "127.0.0.1,localhost",
        "--setenv", "OPENCODE_SERVER_PASSWORD", secrets.token_hex(16), "--chdir", "/home/work", "python3", "/box.py",
    ]


def work_box(folder, data):
    """Like box(), but the model's shell and network are the real server's: it sees the user's home (repos, keys, files), the real tools
    and `/etc`, and reaches any network. Only where there is nothing to protect, and only when the user turns it on. opencode's own config
    stays in a fresh tmpfs home, exactly as in box(), so the user's own config is untouched."""
    here = Path(__file__).resolve().parent
    home = os.environ.get("HOME") or str(Path.home())  # The real home, bound in for the model to work on.
    config = "/home/.config/opencode"
    return [
        "bwrap", "--unshare-pid", "--unshare-ipc", "--unshare-uts", "--unshare-cgroup", "--die-with-parent", "--new-session", "--clearenv",
        "--ro-bind", "/usr", "/usr", "--symlink", "usr/bin", "/bin", "--symlink", "usr/lib", "/lib", "--symlink", "usr/lib64", "/lib64",
        "--ro-bind", "/etc", "/etc", "--proc", "/proc", "--dev", "/dev", "--size", str(BOX_BYTES), "--tmpfs", "/tmp",
        "--tmpfs", "/home", "--bind", home, home,  # Fresh home for opencode; the real home mounted over it for the model to reach.
        "--bind", str(data), "/home/.local/share/opencode", "--ro-bind", str(folder / "work"), "/home/work",
        "--ro-bind", str(folder / "opencode.json"), f"{config}/opencode.json",
        "--ro-bind", str(folder / "AGENTS.md"), f"{config}/AGENTS.md",
        "--ro-bind", str(here / "box.py"), "/box.py", "--ro-bind", os.path.realpath(program() or "opencode"), "/opencode",
        "--setenv", "HOME", "/home", "--setenv", "PATH", "/usr/bin:/bin", "--setenv", "LANG", "C.UTF-8",
        "--setenv", "OPENCODE_WORK", "on", "--setenv", "OPENCODE_SERVER_PASSWORD", secrets.token_hex(16),
        "--chdir", "/home/work", "python3", "/box.py",
    ]


def public_address(host):
    """An address of the internet, or None: the server's own networks stay out of reach. Only IPv4, because devices at home also have public IPv6 addresses."""
    try:
        found = {entry[4][0] for entry in socket.getaddrinfo(host, 443, socket.AF_INET, socket.SOCK_STREAM)}
    except (OSError, UnicodeError):
        return None
    return next((address for address in found if ipaddress.ip_address(address).is_global), None)


def forward(inside, tool_port):
    """One connection from the box: to a public web server, or to the phone's tools, which ask for the secret of the turn."""
    try:
        inside.settimeout(30)
        head = b""
        while b"\r\n\r\n" not in head:
            data = inside.recv(4096)
            if not data or len(head) > HEAD_BYTES:
                return inside.close()
            head += data
        inside.settimeout(None)
        method, target = head.split(b"\r\n", 1)[0].decode("latin-1").split(" ")[:2]
        if method == "CONNECT":
            host, _, port = target.rpartition(":")
            address = public_address(host) if port == "443" else None
            if not address:
                inside.sendall(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n")
                return inside.close()
            outside = socket.create_connection((address, 443), 15)
            inside.sendall(b"HTTP/1.1 200 OK\r\n\r\n")
        elif target.startswith("http://phone.invalid/"):
            outside = socket.create_connection(("127.0.0.1", tool_port), 15)
            outside.sendall(head)
        else:
            inside.sendall(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n")
            return inside.close()
        outside.settimeout(None)
        join(inside, outside)
    except (OSError, ValueError):
        inside.close()
