"""Lets a paired phone talk to the providers and keeps its chats."""

import hashlib
import hmac
import json
import os
import re
import secrets
import shutil
import ssl
import sys
import threading
import time
from functools import partial
from http.server import ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

import mail
from claude import Claude, Custom
from http_json import JsonHandler
from login import Login
from opencode import OpenCode, program
from provider import INTERNAL, LimitError, SignInError, Turn, for_model
from store import Store
from tasks import Tasks, is_task
from tunnel import Tunnel
from weather import is_place, weather

HEARTBEAT = 5
UNUSED_SECONDS = 7 * 86400  # Then a chat is deleted.
CLEAN_SECONDS = 3600
MAX_TURNS = 5  # Each one is a whole Claude Code process.
KEEP_SECONDS = 12 * 3600  # How long a phone can take to come back for a finished answer.
PAIRING_SECONDS = 600
PAIRING_TRIES = 5


class Pairing:
    """One phone. Keeps only the hash of its token."""

    def __init__(self, folder):
        self.code_file = Path(folder, "pairing.json")
        self.phone_file = Path(folder, "phone.sha256")
        self.lock = threading.Lock()

    def new_code(self):
        code = f"{secrets.randbelow(10**8):08}"
        self._save({"hash": digest(code), "expires": time.time() + PAIRING_SECONDS, "tries": PAIRING_TRIES})
        return code

    def pair(self, code):
        """Swaps a valid code for a new token, which replaces the previous phone."""
        with self.lock:
            try:
                state = json.loads(self.code_file.read_text())
            except FileNotFoundError:
                return None
            if state["tries"] <= 0 or time.time() > state["expires"]:
                self.code_file.unlink()
                return None
            if not hmac.compare_digest(digest(code), state["hash"]):
                self._save({**state, "tries": state["tries"] - 1})
                return None
            self.code_file.unlink()
            token = secrets.token_hex(32)
            self.phone_file.write_text(digest(token))
            return token

    def accepts(self, token):
        try:
            return hmac.compare_digest(digest(token), self.phone_file.read_text())
        except FileNotFoundError:
            return False

    def _save(self, state):
        self.code_file.write_text(json.dumps(state))


def digest(text):
    return hashlib.sha256(text.encode()).hexdigest()


def is_file(value):
    return isinstance(value, dict) and all(isinstance(value.get(key), str) for key in ("name", "type", "data")) and (
        value["type"] in ("image/jpeg", "application/pdf") or value["type"].startswith("text/")
    )


def is_message(body):
    text, attachment, tools = body.get("text"), body.get("attachment"), body.get("tools", [])
    return (
        isinstance(text, str) and text.strip() != "" and (attachment is None or is_file(attachment))
        and isinstance(body.get("chat"), (int, type(None))) and isinstance(tools, list)
        and all(isinstance(tool, dict) and isinstance(tool.get("name"), str) for tool in tools)
    )


def custom_values(body):
    """What to save of a new provider, or None if something is wrong."""
    sizes = {"name": 40, "url": 500, "key": 1000, "model": 200}
    if not all(isinstance(body.get(key), str) and len(body[key]) <= size for key, size in sizes.items()):
        return None
    values = {key: body[key].strip() for key in sizes}
    values["url"] = values["url"].rstrip("/").removesuffix("/v1")  # Claude Code adds it.
    try:
        url = urlsplit(values["url"])
        is_url = url.scheme in ("http", "https") and bool(url.hostname) and url.port != 0 and not url.query and not url.fragment
    except ValueError:
        return None
    is_plain = all(re.fullmatch(r"[!-~]*", values[key]) for key in ("url", "key", "model"))
    return values if is_url and is_plain and values["name"] and values["key"] else None


def user_message(body):
    return {"role": "user", "text": body["text"], "attachment": body.get("attachment")}


def turn_id(body):
    return str(body.get("turn", ""))


def describe(provider):
    models = [{"id": key, "name": name, "photos": key in provider.photos} for key, name in provider.models.items()]
    return {
        "id": provider.id, "name": provider.name, "models": models, "efforts": provider.efforts,
        "defaultModel": provider.default_model, "isCustom": provider.is_custom,
        "isFree": provider.is_free,
    }


def working(key, turn):
    """An answer in progress, for an app that started again and does not know of it."""
    texts = [message["text"] for message in list(turn.log) if message["role"] == "user"]
    return {"turn": key, "chat": turn.chat, "texts": texts, "seconds": int(time.monotonic() - turn.started)}


def newest_app(folder):
    """The version of the app that the phone can download, or None."""
    return max((int(file.stem) for file in folder.glob("*.apk") if file.stem.isdecimal()), default=None) if folder else None


def news(folder, version):
    """What that version of the app brings, for its notification. Empty if nobody wrote it."""
    file = folder / f"{version}.txt" if version else None
    return file.read_text(encoding="utf-8").strip()[:300] if file and file.is_file() else ""


def make_server(providers, store, pairing, address, tls=None, custom=None, apps=None, login=None):
    """The first provider is the default. `custom` makes one from what the store has of it. `apps` is the folder of the published app. `login` signs Claude in."""
    by_id = {provider.id: provider for provider in (*providers, *map(custom, store.providers() if custom else ()))}
    turns = {}  # By the id that the phone gave them. Older apps give none, and then have one at a time.
    finished = {}  # Answers that the phone may not have received.
    starting = threading.Lock()
    tasks = Tasks(store, providers[0])

    def delete_chat(chat):
        """The chat goes last, so that a failure can be tried again."""
        for provider, state in store.states(chat).items():
            if provider in by_id:
                by_id[provider].forget(state)
        return store.delete(chat)

    def delete_unused():
        for chat in store.unused(time.time() - UNUSED_SECONDS):
            with starting:
                if chat not in [turn.chat for turn in turns.values()]:
                    delete_chat(chat)

    class Handler(JsonHandler):
        def paired(self):
            if pairing.accepts(self.token()):
                return True
            self.reply(401, {"error": "not paired"})
            return False

        def chat_id(self):
            found = re.fullmatch(r"/chats/(\d{1,15})", self.path)
            return int(found[1]) if found else None

        def task_id(self, action=""):
            found = re.fullmatch(rf"/tasks/(\d{{1,15}}){action}", self.path)
            return int(found[1]) if found else None

        def delete_custom(self):
            found = re.fullmatch(r"/providers/custom(\d{1,15})", self.path)
            if not found or not store.delete_provider(int(found[1])):
                return False
            provider = by_id.pop(f"custom{found[1]}")
            provider.close()
            shutil.rmtree(provider.folder, ignore_errors=True)  # Its copies of the chats, which stay in the store.
            return True

        def do_GET(self):
            if not self.paired():
                return
            if self.path == "/state":
                listed = [describe(provider) for provider in list(by_id.values()) if provider.models or not provider.is_free]
                return self.reply(200, {
                    "providers": listed, "chats": store.chats(), "app": newest_app(apps), "login": login and login.status(),
                    "working": [working(key, turn) for key, turn in list(turns.items()) if key and turn.is_kept],
                })
            if self.path == "/tasks":
                newest = newest_app(apps)
                return self.reply(200, {**tasks.listed(), "app": newest, "news": news(apps, newest)})
            if self.path.startswith("/app/"):
                return self.app(self.path.removeprefix("/app/"))
            messages = store.messages(self.chat_id()) if self.chat_id() else None
            if messages is None:
                return self.reply(404, {"error": "not found"})
            self.reply(200, {"messages": messages})

        def app(self, version):
            """Only the newest, so that the phone gets the version that the user approved or nothing."""
            newest = newest_app(apps)
            if newest is None or version != str(newest):
                return self.reply(404, {"error": "not found"})
            with open(apps / f"{newest}.apk", "rb") as file:
                self.send_response(200)
                self.send_header("Content-Type", "application/vnd.android.package-archive")
                self.send_header("Content-Length", str(os.fstat(file.fileno()).st_size))
                self.end_headers()
                shutil.copyfileobj(file, self.wfile)

        def do_DELETE(self):
            if self.paired():
                if self.path.startswith("/providers/"):
                    return self.reply(200 if self.delete_custom() else 404, {})
                is_deleted = store.delete_task(self.task_id()) if self.task_id() else delete_chat(self.chat_id())
                self.reply(200 if is_deleted else 404, {})

        def do_POST(self):
            if self.path == "/pair":
                body = self.body()
                if body is not None:
                    token = pairing.pair(str(body.get("code", "")))
                    self.reply(200, {"token": token}) if token else self.reply(403, {"error": "wrong code"})
                return
            if not self.paired():
                return
            if self.path.startswith("/stream/"):
                return self.stream(self.path.removeprefix("/stream/"))
            if self.task_id("/run"):
                return self.reply(200 if tasks.try_now(self.task_id("/run")) else 404, {})
            if self.path == "/login" and login:
                url = login.start()
                return self.reply(200, {"url": url}) if url else self.reply(502, {"error": "Claude did not give a page"})
            if self.path not in ("/login/code", "/tasks", "/providers", "/message", "/events", "/more", "/stop", "/result", "/weather"):
                return self.reply(404, {"error": "not found"})
            body = self.body()
            if body is None:
                return
            if self.path == "/login/code":
                is_right = login is not None and login.finish(str(body.get("code", "")).strip())
                return self.reply(200, {}) if is_right else self.reply(403, {"error": "wrong code"})
            if self.path == "/weather":
                if not is_place(body):
                    return self.reply(400, {"error": "bad request"})
                try:
                    return self.reply(200, weather(body["latitude"], body["longitude"]))
                except (OSError, ValueError, LookupError, TypeError) as error:
                    print(f"Weather failed: {error!r}", flush=True)
                    return self.reply(502, {"error": "no weather"})
            if self.path == "/tasks":
                if not is_task(body):
                    return self.reply(400, {"error": "bad request"})
                task = tasks.save(body)
                return self.reply(200 if task else 404, task or {"error": "not found"})
            if self.path == "/providers":
                values = custom_values(body) if custom else None
                if not values:
                    return self.reply(400, {"error": "bad request"})
                provider = custom(store.add_provider(values))
                by_id[provider.id] = provider
                return self.reply(200, describe(provider))
            if self.path == "/message":
                return self.message(body) if is_message(body) else self.reply(400, {"error": "bad request"})
            turn = turns.get(turn_id(body))
            if self.path == "/events":
                turn, start = turn or finished.get(turn_id(body)), body.get("from")
                if not isinstance(start, int) or start < 0:
                    return self.reply(400, {"error": "bad request"})
                return self.follow(turn, start, True) if turn else self.reply(404, {"error": "not found"})
            if self.path == "/more":
                if not is_message(body):
                    return self.reply(400, {"error": "bad request"})
                return self.reply(200 if turn and turn.add(user_message(body), body.get("id")) else 404, {})
            if self.path == "/stop":
                if turn:
                    turn.stop()
                return self.reply(200, {})
            if not isinstance(body.get("content"), list):
                return self.reply(400, {"error": "bad request"})
            result = {"content": body["content"], "isError": bool(body.get("isError"))}
            found = any(turn.answer(body.get("id"), result) for turn in list(turns.values()))
            self.reply(200 if found else 404, {})

        def message(self, body):
            """Answers with one JSON object per line: calls for the phone, unfinished text (`delta`), pages and pictures (`show`), progress (`steps`, `doing`) and earlier replies (`part`), then a reply or an error."""
            provider = by_id.get(body.get("provider") or providers[0].id)
            history = [] if body.get("chat") is None else store.messages(body["chat"])
            if provider is None or history is None:
                return self.reply(404, {"error": "not found"})
            model, effort = body.get("model"), body.get("effort")
            if model not in (None, *provider.models) or effort not in (None, *provider.efforts):
                return self.reply(400, {"error": "bad request"})
            tools = [tool for tool in body.get("tools", []) if provider.can_use_server or tool["name"] not in INTERNAL]
            turn = Turn(tools, body.get("auto") is True, model, effort, body.get("stream") is True)
            turn.chat = body.get("chat")
            turn.can_show = body.get("show") is True
            turn.is_live = body.get("live") is True
            turn.is_kept = body.get("keep") is True
            with starting:
                is_answering = turn.chat is not None and turn.chat in [other.chat for other in turns.values()]
                if turn_id(body) in turns or is_answering or len(turns) >= MAX_TURNS:
                    return self.reply(409, {"error": "busy"})
                turns[turn_id(body)] = turn
            if "open_connection" in turn.offered:
                turn.tunnel = Tunnel(turn)
                turn.proxy = turn.tunnel.url
            threading.Thread(target=self.work, args=(turn, provider, history, body)).start()
            self.follow(turn, 0, body.get("keep") is True)

        def follow(self, turn, index, is_kept):
            """Sends the events from `index` on. A kept turn goes on without the phone, which can follow it again."""
            try:
                self.send_response(200)
                self.send_header("Content-Type", "application/x-ndjson")
                self.end_headers()
                event = {}
                while "reply" not in event and "error" not in event:
                    event = turn.events.get(index, HEARTBEAT) or {}
                    index += bool(event)
                    if is_kept and "call" in event and event["call"]["id"] not in turn.pending:
                        event = {"expired": event["call"]["id"]}
                    # The blank line lets both sides notice a lost connection.
                    self.wfile.write((json.dumps(event).encode() if event else b"") + b"\n")
                    self.wfile.flush()
            except OSError:
                print("The phone disconnected", flush=True)
                if not is_kept:
                    turn.close()

        def stream(self, stream_id):
            """After the 101, the connection carries the bytes of one device connection."""
            tunnels = [turn.tunnel for turn in list(turns.values()) if turn.tunnel]
            tunnel = next((tunnel for tunnel in tunnels if stream_id in tunnel.streams), None)
            stream = tunnel and tunnel.streams.pop(stream_id, None)
            if not stream:
                return self.reply(404, {"error": "not found"})
            self.send_response(101)
            self.end_headers()
            tunnel.attach(stream, self.connection)

        def work(self, turn, provider, history, body):
            """Saves the exchange only when there is a reply, so a failed message can be sent again."""
            chat = body.get("chat")
            turn.log.append(user_message(body))
            last = {"error": f"{provider.name} did not answer"}
            try:
                state = None if chat is None else store.state(chat, provider.id)
                while True:
                    reply, state = provider.answer(turn, for_model([*history, *turn.log]), state)
                    choice, turn.choice = None if turn.is_stopped else turn.choice, None
                    turn.reply(reply, choice)
                    if not turn.next():
                        break
                    turn.events.put({"part": reply})
                saved = store.save(chat, turn.log, provider.id, state)
                last = {"reply": reply, "chat": saved, "stopped": turn.is_stopped, **({"choice": choice} if choice else {})}
            except SignInError:
                last["signIn"] = True
            except LimitError as error:
                last["limit"] = error.seconds
            except Exception as error:  # Whatever it was, the phone must not wait for ever.
                print(f"{provider.name} failed: {error!r}", flush=True)
                last = {"error": str(error).strip() or last["error"]}
            finally:
                turn.close()
                if turn.tunnel:
                    turn.tunnel.close()
                if body.get("keep") is True:
                    finished[turn_id(body)] = turn
                    forget = threading.Timer(KEEP_SECONDS, finished.pop, (turn_id(body), None))
                    forget.daemon = True
                    forget.start()
                del turns[turn_id(body)]
                turn.events.put(last)

    server = ThreadingHTTPServer(address, Handler)
    server.tasks = tasks
    server.delete_unused = delete_unused
    if tls:
        # The handshake runs in the request thread, so a stalled client cannot block the others.
        server.socket = tls.wrap_socket(server.socket, server_side=True, do_handshake_on_connect=False)
    return server


def keep_clean(server):
    while True:
        try:
            server.delete_unused()
        except Exception as error:  # It tries again later.
            print(f"Unused chats failed: {error!r}", flush=True)
        time.sleep(CLEAN_SECONDS)


if __name__ == "__main__":
    os.umask(0o077)
    folder = Path(os.environ["ODINSEYE_CONFIG"])
    if sys.argv[1:] == ["pair"]:
        print(f"Code: {Pairing(folder).new_code()} (valid for {PAIRING_SECONDS // 60} minutes)")
        raise SystemExit
    listen = (os.environ["ODINSEYE_HOST"], int(os.environ["ODINSEYE_PORT"]))
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(folder / "cert.pem", folder / "key.pem")
    available = [Claude(folder / "claude")]
    if program():
        available.append(OpenCode(folder / "opencode", work=os.environ.get("ODINSEYE_OPENCODE_WORK") == "on"))
        available[-1].watch()
    print(f"Listening on {listen[0]}:{listen[1]}", flush=True)
    server = make_server(
        available, Store(folder / "chats.db"), Pairing(folder), listen, context,
        lambda saved: Custom(folder / f"custom{saved['id']}", saved), folder / "app", Login(),
    )
    server.tasks.mail = partial(mail.send, folder / "mail.env")
    server.tasks.start()
    threading.Thread(target=keep_clean, args=(server,), daemon=True).start()
    server.serve_forever()
