import base64
import io
import json
import socket
import sys
import tempfile
import threading
import time
import unittest
from contextlib import closing
from datetime import datetime
from pathlib import Path
from unittest.mock import patch
from urllib.error import HTTPError
from urllib.request import Request, urlopen

import gateway
import tasks
from claude import Claude, Custom, recent
from login import Login
from provider import Provider
from store import Store

# Stands in for the claude command: uses the tool named in the message, like the real one does over MCP.
FAKE = """
import json, os, sys, time, urllib.request
content = json.loads(sys.stdin.readline())["message"]["content"]
text = content[-1]["text"]
server = json.load(open(sys.argv[sys.argv.index("--mcp-config") + 1]))["mcpServers"]["phone"]
def mcp(method, params):
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": method, "params": params}).encode()
    return json.load(urllib.request.urlopen(urllib.request.Request(server["url"], body, server["headers"])))["result"]
out = {"content": content, "resumed": "--resume" in sys.argv}
if "--permission-mode" in sys.argv:
    out["mode"] = sys.argv[sys.argv.index("--permission-mode") + 1], "--settings" in sys.argv
out["chosen"] = [sys.argv[sys.argv.index(o) + 1] for o in ("--model", "--effort") if o in sys.argv]
out["env"] = {k: v for k, v in os.environ.items() if k.startswith(("ANTHROPIC_", "CLAUDE_CONFIG"))}
if text.startswith("model "):
    print(json.dumps({"type": "system", "subtype": "init", "model": text[6:]}))
if text.startswith("use "):
    out["tools"] = [t["name"] for t in mcp("tools/list", {})["tools"]]
    out["answer"] = mcp("tools/call", {"name": text[4:], "arguments": {"a": 1}})
if text == "wait":
    print(json.dumps({"type": "assistant", "message": {"content": [{"type": "text", "text": "So far"}]}}), flush=True)
    event = json.loads(sys.stdin.readline())
    if event["type"] == "control_request":
        print(json.dumps({"type": "result", "is_error": True, "session_id": "s1", "result": None}))
        sys.exit(1)
    out["more"] = event["message"]["content"][-1]["text"]
if text == "stream":
    def emit(event, parent=None):
        print(json.dumps({"type": "stream_event", "event": event, "parent_tool_use_id": parent}), flush=True)
    for word in ("Looking", "Done") if "--include-partial-messages" in sys.argv else ():
        emit({"type": "content_block_start", "content_block": {"type": "thinking"}})
        emit({"type": "content_block_delta", "delta": {"type": "thinking_delta", "thinking": "hm"}})
        emit({"type": "content_block_start", "content_block": {"type": "text", "text": ""}})
        emit({"type": "content_block_delta", "delta": {"type": "text_delta", "text": "from a subagent"}}, "t1")
        emit({"type": "content_block_delta", "delta": {"type": "text_delta", "text": word}})
        emit({"type": "content_block_delta", "delta": {"type": "text_delta", "text": "."}})
if text.startswith("page "):
    out["answer"] = mcp("tools/call", {"name": "show_page", "arguments": {"title": "A page", "html": text[5:]}})
if text.startswith("show "):
    out["answer"] = mcp("tools/call", {"name": "show_image", "arguments": {"path": text[5:], "caption": "A chart"}})
if text.startswith("call "):
    name, arguments = text[5:].split(" ", 1)
    out["answer"] = mcp("tools/call", {"name": name, "arguments": json.loads(arguments)})
if text == "search":
    uses = [{"type": "tool_use", "name": name, "input": {}} for name in ("WebSearch", "WebFetch", "Other", "Bash")]
    print(json.dumps({"type": "assistant", "message": {"content": uses}}), flush=True)
if text.startswith("server "):
    given = {"tool_name": "Bash", "input": {"command": text[7:]}}
    out["answer"] = json.loads(mcp("tools/call", {"name": "server_permission", "arguments": given})["content"][0]["text"])
if text in ("linger", "another"):
    print(json.dumps({"type": "result", "session_id": "s1", "result": "first"}), flush=True)
    if text == "another":
        print(json.dumps({"type": "system", "subtype": "init", "model": "other"}), flush=True)
    time.sleep(1.5 if text == "another" else 15)
if text == "signed out":
    print(json.dumps({"type": "assistant", "error": "authentication_failed", "message": {"content": [{"type": "text", "text": "Please run /login"}]}}))
failed = text in ("fail", "signed out") or text == "lose session" and out["resumed"]
print("not json")
print(json.dumps({"type": "result", "is_error": failed, "session_id": "s1", "result": json.dumps(out)}))
"""
# Stands in for `claude auth`. The file next to it is the session.
FAKE_LOGIN = """
import json, pathlib, sys
session = pathlib.Path(__file__).with_name("session")
if sys.argv[1:] == ["auth", "status"]:
    ends = session.read_text() if session.exists() else None
    print(json.dumps({"loggedIn": ends is not None, "loginExpiresAt": ends}))
    sys.exit(ends is None)
print("Opening browser to sign in…\\nIf the browser didn't open, visit:\\nhttps://claude.ai/oauth/authorize?x=1", flush=True)
print("Paste code here if prompted > ", end="", flush=True)
if sys.stdin.readline().strip() != "right#code":
    sys.exit(1)
session.write_text("2027-01-21T04:14:48.505Z")
"""
SERVER = {"name": "use_server"}
REACH = {"name": "open_connection"}
BATTERY = {"name": "battery", "description": "Battery", "inputSchema": {"type": "object"}}


class Fetch(Provider):
    """Asks a device for a page through the phone."""

    id = name = "fetch"

    def answer(self, turn, messages, state):
        host, port, password = messages[-1]["text"].split()
        proxy = turn.proxy.rpartition(":")[2]
        secret = turn.proxy.split(":")[2].split("@")[0].encode() if password == "right" else b"wrong"
        with socket.create_connection(("127.0.0.1", int(proxy)), 10) as s:
            s.sendall(b"\x05\x01\x02")
            s.recv(2)
            s.sendall(b"\x01\x05phone" + bytes([len(secret)]) + secret)
            if s.recv(2)[1]:
                return "refused", None
            s.sendall(b"\x05\x01\x00\x03" + bytes([len(host)]) + host.encode() + int(port).to_bytes(2, "big"))
            if s.recv(10)[1]:
                return "no connection", None
            s.sendall(b"hello")
            received = b""
            while data := s.recv(65536):
                received += data
        return str(len(received)), None


class Slow(Provider):
    """Does not listen while it works."""

    id = name = "slow"
    go = threading.Event()

    def answer(self, turn, messages, state):
        self.go.wait(10)
        return "+".join(m["text"] for m in messages), None


class Echo(Provider):
    id = "echo"
    name = "Echo"

    def answer(self, turn, messages, state):
        return json.dumps({"seen": [m["text"] for m in messages], "state": state}), "mine"


class GatewayTest(unittest.TestCase):
    def setUp(self):
        Slow.go.clear()
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        script = Path(folder.name, "fake.py")
        script.write_text(FAKE)
        claude = Claude(Path(folder.name, "claude"), (sys.executable, str(script)))
        self.addCleanup(claude.close)
        self.claude = claude
        self.pairing = gateway.Pairing(folder.name)
        self.store = Store(Path(folder.name, "chats.db"))
        self.folder = Path(folder.name)

        def custom(saved):
            provider = Custom(Path(folder.name, f"custom{saved['id']}"), saved, (sys.executable, str(script)))
            self.addCleanup(provider.tool_server.server_close)
            return provider

        self.custom = custom
        login_script = Path(folder.name, "login_fake.py")
        login_script.write_text(FAKE_LOGIN, encoding="utf-8")
        self.login = Login((sys.executable, str(login_script)))
        self.addCleanup(self.login._stop)
        self.server = gateway.make_server(
            [claude, Echo(), Fetch(), Slow()], self.store, self.pairing, ("127.0.0.1", 0), custom=custom,
            apps=self.folder / "app", login=self.login,
        )
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.token = self.pairing.pair(self.pairing.new_code())

    def open(self, path, body=None, token=None, method=None):
        url = f"http://127.0.0.1:{self.server.server_port}{path}"
        headers = {"Authorization": f"Bearer {token or self.token}"}
        data = None if body is None else json.dumps(body).encode()
        return urlopen(Request(url, data, headers, method=method), timeout=20)

    def status(self, *arguments, **options):
        try:
            with self.open(*arguments, **options) as response:
                return response.status
        except HTTPError as error:
            with error:
                return error.code

    def get(self, path):
        with self.open(path) as response:
            return json.load(response)

    def send(self, body, on_call=None):
        """Plays the phone: answers each call and returns the last event."""
        with self.open("/message", body) as response:
            for line in response:
                event = json.loads(line) if line.strip() else {}
                if "call" in event:
                    on_call(event["call"])
        return {**event, "reply": json.loads(event["reply"])} if "reply" in event else event

    def test_pairing_code_works_once(self):
        code = self.pairing.new_code()
        with self.open("/pair", {"code": code}, "none") as response:
            token = json.load(response)["token"]
        self.assertEqual(self.status("/pair", {"code": code}), 403)
        self.assertTrue(self.pairing.accepts(token))
        self.assertFalse(self.pairing.accepts(self.token), "the previous phone must lose access")

    def test_pairing_code_stops_after_too_many_tries(self):
        code = self.pairing.new_code()
        for _ in range(gateway.PAIRING_TRIES):
            self.assertIsNone(self.pairing.pair("wrong"))
        self.assertIsNone(self.pairing.pair(code))

    def test_pairing_code_expires(self):
        code = self.pairing.new_code()
        with patch("gateway.time.time", return_value=time.time() + gateway.PAIRING_SECONDS + 1):
            self.assertIsNone(self.pairing.pair(code))

    def test_unpaired_phone_gets_nothing(self):
        chat = self.send({"text": "hi"})["chat"]["id"]
        self.assertEqual(self.status("/message", {"text": "hi"}, "other"), 401)
        self.assertEqual(self.status("/result", {"id": "x", "content": []}, "other"), 401)
        self.assertEqual(self.status("/state", token="other"), 401)
        self.assertEqual(self.status(f"/chats/{chat}", token="other"), 401)
        self.assertEqual(self.status(f"/chats/{chat}", token="other", method="DELETE"), 401)
        self.assertEqual(len(self.store.chats()), 1)

    def test_rejects_bad_messages(self):
        program = {"name": "a", "type": "application/x-sh", "data": ""}
        for body in ({}, [], {"text": " "}, {"text": "hi", "attachment": 3}, {"text": "hi", "attachment": program},
                     {"text": "hi", "tools": [1]}, {"text": "hi", "chat": "1"}):
            self.assertEqual(self.status("/message", body), 400, body)
        self.assertEqual(self.status("/message", {"text": "hi", "chat": 99}), 404)
        self.assertEqual(self.status("/message", {"text": "hi", "provider": "none"}), 404)

    def test_chat_is_kept_continued_and_deleted(self):
        photo = {"name": "photo.jpg", "type": "image/jpeg", "data": "aGk="}
        first = self.send({"text": "what  is this?", "attachment": photo})
        chat = first["chat"]["id"]
        self.assertEqual([c["type"] for c in first["reply"]["content"]], ["image", "text"])
        second = self.send({"text": "and now?", "chat": chat})["reply"]
        self.assertTrue(second["resumed"])
        self.assertEqual(len(second["content"]), 1, "Claude already has the rest in its session")
        state = self.get("/state")
        self.assertEqual([p["id"] for p in state["providers"]], ["claude", "echo", "fetch", "slow"])
        self.assertIn({"id": "opus", "name": "Opus", "photos": False}, state["providers"][0]["models"])
        self.assertEqual((state["providers"][1]["models"], state["providers"][1]["efforts"]), ([], []))
        self.assertEqual([c["title"] for c in state["chats"]], ["what is this?"])
        messages = self.get(f"/chats/{chat}")["messages"]
        self.assertEqual([m["role"] for m in messages], ["user", "assistant"] * 2)
        self.assertEqual(messages[0]["attachment"], photo)
        self.assertEqual(self.status(f"/chats/{chat}", method="DELETE"), 200)
        self.assertEqual(self.status(f"/chats/{chat}"), 404)

    def transcripts(self, session):
        """Makes what Claude Code keeps of a session, next to another one."""
        home = self.folder / "home"
        project = home / "projects" / "a-project"
        (project / session).mkdir(parents=True)
        (project / session / "result.txt").write_text("secret")
        for name in (session, "other"):
            (project / f"{name}.jsonl").write_text("secret")
        (project / "memory").mkdir()
        environment = patch.dict("os.environ", {"CLAUDE_CONFIG_DIR": str(home)})
        environment.start()
        self.addCleanup(environment.stop)
        return lambda: sorted(file.name for file in project.iterdir())

    def test_deleting_a_chat_deletes_its_transcript(self):
        left = self.transcripts("s1")
        chat = self.send({"text": "one"})["chat"]["id"]
        self.assertEqual(self.status(f"/chats/{chat}", method="DELETE"), 200)
        self.assertEqual(left(), ["memory", "other.jsonl"])

    def test_a_session_without_a_name_deletes_nothing(self):
        left = self.transcripts("s1")
        for session in ("", "*", "../a-project"):
            self.claude.forget(json.dumps([session, 2]))
        self.assertEqual(left(), ["memory", "other.jsonl", "s1", "s1.jsonl"])

    def test_replaced_session_is_deleted(self):
        left = self.transcripts("old")
        chat = self.send({"text": "one"})["chat"]["id"]
        self.store.save(chat, [], "claude", json.dumps(["old", 9]))
        self.assertFalse(self.send({"text": "two", "chat": chat})["reply"]["resumed"])
        self.assertEqual(left(), ["memory", "other.jsonl"])

    def test_unused_chats_are_deleted(self):
        left = self.transcripts("s1")
        old, recent_one, busy = (self.send({"text": text})["chat"]["id"] for text in ("old", "recent", "busy"))
        task = self.task()
        self.make_due(task)
        self.run_tasks("Hi")
        kept = self.get("/tasks")["tasks"][0]["chat"]
        now = time.time()
        with closing(self.store.connect()) as db, db:
            for chat, days in ((old, 7.1), (recent_one, 6.9), (busy, 30), (kept, 30)):
                db.execute("UPDATE chats SET updated = ? WHERE id = ?", (now - days * 86400, chat))
        answer = self.open("/message", {"text": "hi", "chat": busy, "provider": "slow"})
        self.server.delete_unused()
        self.assertEqual({chat["id"] for chat in self.store.chats()}, {recent_one, busy, kept})
        self.assertNotIn("s1.jsonl", left())
        Slow.go.set()
        with answer:
            self.assertIn(b"reply", answer.read())

    def test_changing_provider_keeps_the_conversation(self):
        chat = self.send({"text": "one"})["chat"]["id"]
        echo = self.send({"text": "two", "chat": chat, "provider": "echo"})["reply"]
        self.assertEqual((echo["seen"][0], echo["seen"][-1], echo["state"]), ("one", "two", None))
        back = self.send({"text": "three", "chat": chat, "provider": "claude"})["reply"]
        self.assertFalse(back["resumed"], "its session missed a message")
        self.assertIn("two", [c["text"] for c in back["content"]])
        self.assertEqual(self.send({"text": "four", "chat": chat, "provider": "echo"})["reply"]["state"], "mine")

    def test_lost_session_starts_again_with_the_whole_chat(self):
        chat = self.send({"text": "one"})["chat"]["id"]
        reply = self.send({"text": "lose session", "chat": chat})["reply"]
        self.assertFalse(reply["resumed"])
        self.assertIn("one", [c["text"] for c in reply["content"]])

    def test_text_file_is_sent_as_text(self):
        data = base64.b64encode("año".encode()).decode()
        reply = self.send({"text": "read", "attachment": {"name": "a.txt", "type": "text/plain", "data": data}})
        self.assertEqual(reply["reply"]["content"][0]["text"], "File a.txt:\naño")

    def test_model_uses_a_phone_capability(self):
        calls = []

        def answer(call):
            calls.append((call["name"], call["arguments"]))
            content = [{"type": "text", "text": "80%"}]
            self.assertEqual(self.status("/result", {"id": call["id"], "content": content}), 200)

        event = self.send({"text": "use battery", "tools": [BATTERY]}, answer)
        self.assertEqual(calls, [("battery", {"a": 1})])
        self.assertEqual(event["reply"]["tools"], ["battery"])
        self.assertEqual(event["reply"]["answer"], {"content": [{"type": "text", "text": "80%"}], "isError": False})
        self.assertEqual(self.store.messages(event["chat"]["id"])[1]["senses"], ["battery"])

    def test_capability_that_is_off_never_reaches_the_phone(self):
        event = self.send({"text": "use location", "tools": [BATTERY]}, lambda _: self.fail("called"))
        self.assertTrue(event["reply"]["answer"]["isError"])

    def test_gateway_is_free_after_the_phone_disconnects(self):
        with patch("gateway.HEARTBEAT", 0.1):
            response = self.open("/message", {"text": "use battery", "tools": [BATTERY]})
            response.readline()
            self.assertEqual(self.status("/message", {"text": "hi"}), 409)
            response.close()
            for _ in range(50):
                try:
                    self.send({"text": "hi"})
                    break
                except HTTPError as error:
                    error.close()
                time.sleep(0.1)
        self.assertEqual([c["title"] for c in self.store.chats()], ["hi"], "nothing is saved without a reply")

    def follow(self, turn, start):
        with self.open("/events", {"turn": turn, "from": start}) as response:
            return [json.loads(line) for line in response if line.strip()]

    def test_kept_answer_goes_on_without_the_phone(self):
        with patch("gateway.HEARTBEAT", 0.1):
            self.open("/message", {"text": "a", "turn": "k", "keep": True, "provider": "slow"}).close()
            time.sleep(0.5)
            Slow.go.set()
            events = self.follow("k", 0)
        self.assertEqual(events[-1]["reply"], "a")
        self.assertEqual(self.follow("k", len(events) - 1), events[-1:], "it can be asked for again")
        self.assertEqual([m["text"] for m in self.store.messages(events[-1]["chat"]["id"])], ["a", "a"])
        self.assertEqual(self.send({"text": "hi", "chat": events[-1]["chat"]["id"]})["chat"], self.store.chats()[0])
        self.assertEqual(self.status("/events", {"turn": "other", "from": 0}), 404)
        self.assertEqual(self.status("/events", {"turn": "k", "from": "0"}), 400)
        self.assertEqual(self.status("/events", {"turn": "k", "from": 0}, "other"), 401)

    def test_app_that_starts_again_learns_what_is_in_progress(self):
        self.open("/message", {"text": "a", "turn": "k", "keep": True, "provider": "slow"}).close()
        for _ in range(2):  # The phone repeats it when it does not get the answer.
            self.assertEqual(self.status("/more", {"text": "b", "turn": "k", "id": "1"}), 200)
        [found] = self.get("/state")["working"]
        self.assertEqual((found["turn"], found["chat"], found["texts"]), ("k", None, ["a"]))
        Slow.go.set()
        self.assertEqual(self.follow("k", 0)[-1]["reply"], "a+a+b", "taken once")
        self.assertEqual(self.get("/state")["working"], [])

    def test_phone_that_comes_back_gets_only_calls_that_still_wait(self):
        response = self.open("/message", {"text": "use battery", "turn": "k", "keep": True, "tools": [BATTERY]})
        call = json.loads(response.readline())["call"]
        response.close()
        again = self.open("/events", {"turn": "k", "from": 0})
        self.assertEqual(json.loads(again.readline())["call"], call)
        again.close()
        self.open("/result", {"id": call["id"], "content": []}).close()
        events = self.follow("k", 0)
        self.assertEqual(events[0], {"expired": call["id"]})
        self.assertFalse(json.loads(events[-1]["reply"])["answer"]["isError"])

    def add_custom(self, **changes):
        body = {"name": "Friend", "url": "http://model.test:1/v1/", "key": "secret", "model": "local", **changes}
        with self.open("/providers", body) as response:
            return json.load(response)

    def test_added_provider_answers_with_its_own_server(self):
        added = self.add_custom()
        self.assertEqual((added["id"], added["defaultModel"], added["isCustom"]), ("custom1", "local", True))
        self.assertNotIn("secret", json.dumps(self.get("/state")))
        event = self.send({"text": "use battery", "provider": "custom1", "tools": [BATTERY, SERVER, REACH], "auto": True},
                          lambda call: self.open("/result", {"id": call["id"], "content": []}).close())
        reply = event["reply"]
        self.assertEqual((reply["tools"], reply["chosen"]), (["battery"], ["local"]))
        self.assertNotIn("mode", reply, "it must not work on the server")
        self.assertEqual((reply["env"]["ANTHROPIC_BASE_URL"], reply["env"]["ANTHROPIC_API_KEY"]), ("http://model.test:1", "secret"))
        self.assertIn("custom1", reply["env"]["CLAUDE_CONFIG_DIR"])
        self.assertNotIn("ANTHROPIC_API_KEY", self.send({"text": "hi"})["reply"]["env"])
        again = gateway.make_server([Echo()], self.store, self.pairing, ("127.0.0.1", 0), custom=self.custom)
        self.addCleanup(again.server_close)
        self.assertEqual(self.status("/providers/custom1", method="DELETE"), 200)
        self.assertFalse((self.folder / "custom1").exists())
        self.assertEqual(self.status("/providers/custom1", method="DELETE"), 404)
        self.assertEqual(self.status("/providers/claude", method="DELETE"), 404)
        self.assertEqual(self.status("/message", {"text": "hi", "provider": "custom1"}), 404)
        self.assertEqual(self.status(f"/chats/{event['chat']['id']}"), 200)
        self.assertEqual(self.add_custom()["id"], "custom2", "a new one must not get the chats of another")

    def test_signs_in_from_the_phone(self):
        self.assertEqual(self.get("/state")["login"], {"isIn": False, "expires": None})
        self.assertEqual(self.status("/login/code", {"code": "right#code"}), 403, "there is no attempt yet")
        for code, status in (("wrong", 403), ("right#code\nmore", 403), ("right#code", 200)):
            with self.open("/login", {}) as response:
                self.assertEqual(json.load(response)["url"], "https://claude.ai/oauth/authorize?x=1")
            self.assertEqual(self.status("/login/code", {"code": code}), status)
        self.assertEqual(self.get("/state")["login"], {"isIn": True, "expires": 1800504888.505})
        self.assertEqual(self.status("/login/code", {"code": "right#code"}), 403, "a code works once")
        self.assertEqual(self.status("/login", {}, token="wrong"), 401)

    def test_a_message_says_that_the_session_ended(self):
        self.assertTrue(self.send({"text": "signed out"})["signIn"])
        self.assertNotIn("signIn", self.send({"text": "fail"}))
        self.add_custom()
        self.assertNotIn("signIn", self.send({"text": "signed out", "provider": "custom1"}))

    def test_says_what_the_newest_app_brings(self):
        self.assertEqual([self.get("/tasks")[key] for key in ("app", "news")], [None, ""])
        (self.folder / "app").mkdir()
        (self.folder / "app/10.apk").write_bytes(b"app")
        (self.folder / "app/9.txt").write_text("Old")
        self.assertEqual([self.get("/tasks")[key] for key in ("app", "news")], [10, ""])
        (self.folder / "app/10.txt").write_text("Llueve en la app\n", encoding="utf-8")
        self.assertEqual(self.get("/tasks")["news"], "Llueve en la app")

    def test_tells_only_rain_and_storms(self):
        def sky(code):
            answer = io.BytesIO(json.dumps({"current": {"weather_code": code, "is_day": 0}}).encode())
            with patch("weather.urllib.request.urlopen", return_value=answer) as asked:
                with self.open("/weather", {"latitude": 40.41678, "longitude": -3}) as response:
                    found = json.load(response)
            self.assertIn("latitude=40.4&longitude=-3.0&", asked.call_args[0][0])
            return found

        self.assertEqual(sky(61), {"sky": "rain", "isDay": False})
        self.assertEqual([sky(code)["sky"] for code in (0, 3, 45, 53, 73, 81, 85, 95, 99)], [None] * 3 + ["rain", None, "rain", None, "storm", "storm"])
        for place in ({}, {"latitude": 91, "longitude": 0}, {"latitude": "1", "longitude": 0}, {"latitude": float("nan"), "longitude": 0}):
            self.assertEqual(self.status("/weather", place), 400)
        with patch("weather.urllib.request.urlopen", side_effect=OSError("down")):
            self.assertEqual(self.status("/weather", {"latitude": 1, "longitude": 1}), 502)

    def test_offers_only_the_newest_app(self):
        self.assertIsNone(self.get("/state")["app"])
        (self.folder / "app").mkdir()
        for version in (9, 10):
            (self.folder / "app" / f"{version}.apk").write_bytes(b"app %d" % version)
        (self.folder / "app" / "11.apk.new").write_bytes(b"half copied")
        self.assertEqual(self.get("/state")["app"], 10)
        with self.open("/app/10") as response:
            self.assertEqual((response.read(), response.headers["Content-Length"]), (b"app 10", "6"))
        for path in ("/app/9", "/app/11", "/app/../chats.db"):
            self.assertEqual(self.status(path), 404)
        self.assertEqual(self.status("/app/10", token="wrong"), 401)

    def test_added_provider_without_model_uses_the_first_listed(self):
        self.add_custom(model="")
        self.assertIn("error", self.send({"text": "hi", "provider": "custom1"}))
        with patch.object(Custom, "first_model", return_value="found"):
            self.assertEqual(self.send({"text": "hi", "provider": "custom1"})["reply"]["chosen"], ["found"])

    def test_rejects_bad_providers(self):
        good = {"name": "a", "url": "http://a", "key": "k", "model": ""}
        for change in ({"name": " "}, {"key": ""}, {"key": "a\nb"}, {"url": "a:1"}, {"url": "file:///etc"}, {"url": "http://"},
                       {"url": "http://a:x"}, {"model": None}):
            self.assertEqual(self.status("/providers", {**good, **change}), 400, change)
        self.assertEqual(self.status("/providers", good, "other"), 401)
        self.assertEqual(self.store.providers(), [])

    def test_unexpected_error_still_ends_the_answer(self):
        with patch.object(Echo, "answer", side_effect=KeyError("x")):
            self.assertEqual(self.send({"text": "hi", "provider": "echo"}), {"error": "'x'"})

    def test_server_commands_need_the_user(self):
        asked = []

        def decide(call):
            asked.append((call["name"], call["arguments"]["what"]))
            said_no = "rm" in call["arguments"]["what"]
            self.open("/result", {"id": call["id"], "content": [], "isError": said_no}).close()

        yes = self.send({"text": "server ls", "tools": [SERVER]}, decide)["reply"]["answer"]
        self.assertEqual(yes, {"behavior": "allow", "updatedInput": {"command": "ls"}})
        self.assertEqual(self.send({"text": "server rm x", "tools": [SERVER]}, decide)["reply"]["answer"]["behavior"], "deny")
        self.assertEqual(asked, [("use_server", "Bash:\nls"), ("use_server", "Bash:\nrm x")])

    def test_auto_mode_only_when_the_user_chose_it(self):
        def mode(**extra):
            return self.send({"text": "hi", "tools": [SERVER], **extra})["reply"]["mode"]

        self.assertEqual(mode(auto=True), ["auto", False])
        self.assertEqual(mode(), ["default", True])
        self.assertEqual(mode(auto="yes"), ["default", True])
        self.assertNotIn("mode", self.send({"text": "hi", "auto": True})["reply"])

    def test_model_cannot_call_what_is_internal(self):
        event = self.send({"text": "use use_server", "tools": [SERVER]}, lambda _: self.fail("called"))
        self.assertTrue(event["reply"]["answer"]["isError"])
        self.assertEqual(event["reply"]["tools"], ["server_permission"])

    def test_model_shows_a_picture_of_the_server(self):
        png = b"\x89PNG\r\n\x1a\n picture"
        (self.folder / "claude/work/a.png").write_bytes(png)
        picture = {"name": "a.png", "type": "image/png", "data": base64.b64encode(png).decode()}
        with self.open("/message", {"text": "show a.png", "tools": [SERVER], "show": True}) as response:
            events = [json.loads(line) for line in response if line.strip()]
        self.assertEqual(events[0], {"show": picture, "caption": "A chart"})
        chat = events[-1]["chat"]["id"]
        messages = self.get(f"/chats/{chat}")["messages"]
        self.assertEqual([(m["role"], m["text"], m["attachment"]) for m in messages[:2]], [
            ("user", "show a.png", None), ("assistant", "A chart", picture),
        ])
        self.assertTrue(self.send({"text": "hi", "chat": chat, "tools": [SERVER]})["reply"]["resumed"])
        seen = self.send({"text": "hi", "chat": chat, "provider": "echo"})["reply"]["seen"]
        self.assertEqual(seen[:2], ["show a.png", "[Picture shown to the user: A chart]"])

    def test_only_pictures_are_shown_and_only_with_the_server(self):
        (self.folder / "claude/work/a.txt").write_text("secret")
        (self.folder / "claude/work/big.png").write_bytes(b"\x89PNG\r\n\x1a\n" + bytes(8 * 1024 * 1024))
        (self.folder / "claude/work/b.png").write_bytes(b"\x89PNG\r\n\x1a\n")
        for path in ("a.txt", "big.png", "missing.png", ".", "/dev/zero"):
            self.assertTrue(self.send({"text": f"show {path}", "tools": [SERVER], "show": True})["reply"]["answer"]["isError"], path)
        self.assertTrue(self.send({"text": "show b.png", "show": True})["reply"]["answer"]["isError"])

    def test_model_makes_a_page(self):
        with self.open("/message", {"text": "page <b>é</b>", "show": True}) as response:
            events = [json.loads(line) for line in response if line.strip()]
        page = {"name": "A page", "type": "text/html", "data": base64.b64encode("<b>é</b>".encode()).decode()}
        self.assertEqual(events[0], {"show": page, "caption": "A page"})
        chat = events[-1]["chat"]["id"]
        self.assertEqual(self.get(f"/chats/{chat}")["messages"][1]["attachment"], page)
        self.store.save(chat, [], "claude", None)  # A lost session gets the page again, to be able to change it.
        content = self.send({"text": "hi", "chat": chat})["reply"]["content"]
        self.assertIn({"type": "text", "text": "File A page:\n<b>é</b>"}, content)
        self.assertTrue(self.send({"text": f"page {'x' * (2 * 1024 * 1024 + 1)}", "show": True})["reply"]["answer"]["isError"])

    def test_an_app_that_cannot_show_pages_gets_none(self):
        event = self.send({"text": "use show_page", "tools": [SERVER]})
        self.assertEqual(event["reply"]["tools"], ["server_permission"])
        self.assertTrue(event["reply"]["answer"]["isError"])

    def events(self, body):
        with self.open("/message", body) as response:
            return [json.loads(line) for line in response if line.strip()]

    def test_model_gives_options_to_choose(self):
        options = [{"title": "Yes, to dev", "detail": "You can try it", "recommended": True}, {"title": "Not yet"}]
        last = self.events({"text": "call ask_choice " + json.dumps({"question": "Publish it?", "options": options}), "live": True})[-1]
        self.assertFalse(json.loads(last["reply"])["answer"]["isError"])
        options[1].update(detail="", recommended=False)
        self.assertEqual(json.loads(base64.b64decode(last["choice"]["data"])), {"question": "Publish it?", "options": options})
        chat = last["chat"]["id"]
        self.assertEqual(self.get(f"/chats/{chat}")["messages"][1]["attachment"], last["choice"])
        self.assertNotIn("choice", self.events({"text": "Not yet", "chat": chat, "live": True})[-1])
        seen = self.send({"text": "hi", "chat": chat, "provider": "echo"})["reply"]["seen"]
        self.assertTrue(seen[1].endswith("\n\nPublish it? [Yes, to dev / Not yet]"), seen[1])

    def test_model_shows_its_steps_and_what_it_does(self):
        steps = "call show_steps " + json.dumps({"steps": ["Change it", "Test it"], "current": 2})
        self.assertEqual(self.events({"text": steps, "live": True})[0], {"steps": ["Change it", "Test it"], "current": 1})
        self.assertEqual(self.events({"text": "search", "live": True})[:-1], [{"doing": "web"}, {"doing": "server"}])

    def test_wrong_steps_and_options_are_refused(self):
        one, two = {"title": "a"}, [{"title": "a"}, {"title": "b"}]
        for name, arguments in (
            ("ask_choice", {"question": "?", "options": [one]}), ("ask_choice", {"question": " ", "options": two}),
            ("ask_choice", {"question": "?", "options": [one, "b"]}), ("show_steps", {"steps": ["a"], "current": 1}),
            ("show_steps", {"steps": ["a", "b"], "current": 3}), ("show_steps", {"steps": ["a", "b"], "current": True}),
        ):
            events = self.events({"text": f"call {name} {json.dumps(arguments)}", "live": True})
            self.assertEqual(len(events), 1, arguments)
            self.assertTrue(json.loads(events[0]["reply"])["answer"]["isError"], arguments)

    def test_an_older_app_gets_no_steps_nor_options(self):
        event = self.send({"text": "use ask_choice", "tools": [SERVER]})
        self.assertEqual(event["reply"]["tools"], ["server_permission"])
        self.assertTrue(event["reply"]["answer"]["isError"])
        self.assertEqual(len(self.events({"text": "search"})), 1)

    def reach(self, password, allow):
        """Plays the phone, with a device that answers 1 MB and closes."""
        got = []

        def serve(phone):
            got.append(phone.recv(5))
            phone.sendall(b"x" * 1_000_000)
            phone.close()

        def connect(call):
            self.assertEqual((call["name"], call["arguments"]["host"]), ("open_connection", "router"))
            if allow:
                phone = socket.create_connection(self.server.server_address, 10)
                path = f"/stream/{call['arguments']['stream']}"
                phone.sendall(f"POST {path} HTTP/1.1\r\nAuthorization: Bearer {self.token}\r\n\r\n".encode())
                head = b""
                while not head.endswith(b"\r\n\r\n"):
                    head += phone.recv(1)
                self.assertIn(b" 101 ", head)
                threading.Thread(target=serve, args=(phone,)).start()
            self.open("/result", {"id": call["id"], "content": [], "isError": not allow}).close()

        body = {"text": f"router 80 {password}", "provider": "fetch", "tools": [REACH]}
        with self.open("/message", body) as response:
            for line in response:
                event = json.loads(line) if line.strip() else {}
                if "call" in event:
                    connect(event["call"])
        return event["reply"], got

    def test_tunnel_carries_a_device_connection(self):
        self.assertEqual(self.reach("right", True), ("1000000", [b"hello"]))

    def test_tunnel_needs_its_password_and_the_user(self):
        self.assertEqual(self.reach("wrong", True), ("refused", []))
        self.assertEqual(self.reach("right", False), ("no connection", []))

    def test_unpaired_stream_is_refused(self):
        self.assertEqual(self.status("/stream/x", {}, "other"), 401)
        self.assertEqual(self.status("/stream/x", {}), 404)

    def meanwhile(self, body, action):
        """All events of a message, running `action` while the model works."""
        with self.open("/message", body) as response:
            time.sleep(1)
            action()
            return [json.loads(line) for line in response if line.strip()]

    def test_message_while_working_reaches_claude(self):
        events = self.meanwhile({"text": "wait"}, lambda: self.assertEqual(self.status("/more", {"text": "and this"}), 200))
        self.assertEqual(json.loads(events[-1]["reply"])["more"], "and this")
        chat = events[-1]["chat"]["id"]
        self.assertEqual([m["text"] for m in self.store.messages(chat)[:2]], ["wait", "and this"])
        self.assertTrue(self.send({"text": "next", "chat": chat})["reply"]["resumed"])

    def test_stop_keeps_the_chat_and_what_was_said(self):
        event = self.meanwhile({"text": "wait"}, lambda: self.assertEqual(self.status("/stop", {"a": 1}), 200))[-1]
        self.assertEqual((event["reply"], event["stopped"]), ("So far", True))
        chat = event["chat"]["id"]
        self.assertEqual([m["text"] for m in self.store.messages(chat)], ["wait", "So far"])
        self.assertTrue(self.send({"text": "next", "chat": chat})["reply"]["resumed"])

    def test_chats_are_answered_at_the_same_time(self):
        def others():
            self.assertEqual(self.send({"text": "hi", "turn": "b"})["reply"]["content"][0]["text"], "hi")
            self.assertEqual(self.status("/message", {"text": "hi", "turn": "a"}), 409)
            self.assertEqual(self.status("/message", {"text": "hi", "turn": "b", "chat": chat}), 409)
            self.assertEqual(self.status("/more", {"text": "x", "turn": "b"}), 404)
            self.assertEqual(self.status("/stop", {"turn": "b"}), 200)
            self.assertEqual(self.status("/more", {"text": "for a", "turn": "a"}), 200)

        chat = self.send({"text": "hi"})["chat"]["id"]
        event = self.meanwhile({"text": "wait", "turn": "a", "chat": chat}, others)[-1]
        self.assertEqual((json.loads(event["reply"])["more"], event["stopped"]), ("for a", False))
        self.assertEqual(len(self.store.chats()), 2)

    def test_each_chat_has_only_its_own_tools(self):
        def other(call):
            self.assertEqual(call["name"], "battery")
            reply = self.send({"text": "use battery", "turn": "b"}, lambda _: self.fail("called"))["reply"]
            self.assertEqual((reply["tools"], reply["answer"]["isError"]), ([], True))
            self.open("/result", {"id": call["id"], "content": []}).close()

        reply = self.send({"text": "use battery", "turn": "a", "tools": [BATTERY]}, other)["reply"]
        self.assertFalse(reply["answer"]["isError"])

    def test_there_is_a_limit_of_chats_at_once(self):
        with patch("gateway.MAX_TURNS", 1):
            self.meanwhile({"text": "a", "turn": "a", "provider": "slow"}, lambda: (
                self.assertEqual(self.status("/message", {"text": "b", "turn": "b"}), 409), Slow.go.set(),
            ))

    def test_message_waits_if_the_provider_does_not_listen(self):
        def more():
            self.assertEqual(self.status("/more", {"text": "b"}), 200)
            Slow.go.set()

        events = self.meanwhile({"text": "a", "provider": "slow"}, more)
        self.assertEqual((events[0]["part"], events[1]["reply"]), ("a", "a+a+b"))
        self.assertEqual([m["text"] for m in self.store.messages(events[1]["chat"]["id"])], ["a", "a", "b", "a+a+b"])

    def test_message_with_nothing_running_is_refused(self):
        self.assertEqual(self.status("/more", {"text": "late"}), 404)
        self.assertEqual(self.status("/more", {"text": "x"}, "other"), 401)
        self.assertEqual(self.status("/stop", {"a": 1}, "other"), 401)

    def test_model_and_effort_reach_claude(self):
        self.assertEqual(self.send({"text": "hi"})["reply"]["chosen"], [])
        first = self.send({"text": "hi", "model": "haiku", "effort": "max"})
        self.assertEqual(first["reply"]["chosen"], ["haiku", "max"])
        second = self.send({"text": "hi", "model": "opus", "chat": first["chat"]["id"]})["reply"]
        self.assertEqual((second["chosen"], second["resumed"]), (["opus"], True))

    def test_text_arrives_while_it_is_written(self):
        events = self.meanwhile({"text": "stream", "stream": True}, lambda: None)
        expected = [{"delta": text, "isNew": new} for text, new in (("", True), ("Looking", False), (".", False))]
        expected += [{"delta": text, "isNew": new} for text, new in (("", True), ("Done", False), (".", False))]
        self.assertEqual(events[:-1], expected)
        self.assertIn("reply", events[-1])

    def test_an_app_that_does_not_ask_gets_no_deltas(self):
        events = self.meanwhile({"text": "stream"}, lambda: None)
        self.assertEqual([list(event) for event in events], [["reply", "chat", "stopped"]])

    def test_the_default_model_is_learned_from_new_chats(self):
        def default():
            return self.get("/state")["providers"][0]["defaultModel"]

        self.assertEqual(default(), "")
        chat = self.send({"text": "model claude-opus-5-6"})["chat"]["id"]
        self.assertEqual(default(), "Opus 5.6")
        self.send({"text": "model claude-haiku-4-5", "model": "haiku"})
        self.send({"text": "model claude-haiku-4-5", "chat": chat})
        self.assertEqual(default(), "Opus 5.6")
        for model, name in (("claude-haiku-4-5-20251001", "Haiku 4.5"), ("claude-opus-5-20260101", "Opus 5"), ("other", "other")):
            self.send({"text": f"model {model}"})
            self.assertEqual(default(), name)

    def test_unknown_model_or_effort_is_refused(self):
        for wrong in ({"model": "--resume"}, {"effort": "huge"}, {"model": ["opus"]}, {"model": "opus", "provider": "echo"}):
            self.assertEqual(self.status("/message", {"text": "hi", **wrong}), 400)

    def test_reply_does_not_wait_for_background_commands(self):
        with patch("claude.IDLE_SECONDS", 0.5):
            start = time.monotonic()
            events = self.meanwhile({"text": "linger"}, lambda: None)
            self.assertLess(time.monotonic() - start, 8)
            self.assertEqual(events[-1]["reply"], "first")
            events = self.meanwhile({"text": "another"}, lambda: None)
            self.assertEqual(events[0]["part"], "first")
            self.assertIn("content", json.loads(events[-1]["reply"]))

    def test_failure_is_reported_and_not_saved(self):
        self.assertIn("error", self.send({"text": "fail"}))
        self.assertEqual(self.store.chats(), [])

    def task(self, **changes):
        body = {"name": "News", "what": "Tell me the news", "kind": "daily", "time": "08:00", "days": [], "always": True, "active": True}
        with self.open("/tasks", {**body, **changes}) as response:
            return json.load(response)

    def run_tasks(self, reply):
        """Runs what is due, with a model that gives this reply. Returns what the model was asked."""
        asked = []

        def answer(_, turn, messages, state):
            asked.append(messages[0]["text"])
            self.assertEqual((turn.tools, turn.can_use_server, state), ([], False, None), "a task has only the web")
            if isinstance(reply, Exception):
                raise reply
            return reply, "state"

        with patch.object(Claude, "answer", answer):
            while self.server.tasks.step():
                pass
        return asked

    def make_due(self, task):
        self.store.update_task(task["id"], next=time.time() - 1)

    def test_task_runs_at_its_time_and_keeps_a_chat(self):
        task = self.task()
        self.assertEqual(self.run_tasks("early"), [])
        for reply in ("# **First**\nmore", "Second"):
            self.make_due(task)
            self.assertIn("Tell me the news", self.run_tasks(reply)[0])
        listed = self.get("/tasks")["tasks"][0]
        self.assertEqual((listed["result"], listed["notice"], listed["active"]), ("ok", "Second", True))
        self.assertGreater(listed["next"], time.time())
        self.assertEqual([c["title"] for c in self.store.chats()], ["News"])
        messages = self.get(f"/chats/{listed['chat']}")["messages"]
        self.assertEqual([m["role"] for m in messages], ["task", "assistant"] * 2)
        datetime.fromisoformat(messages[0]["text"])
        reply = self.send({"text": "tell me more", "chat": listed["chat"]})["reply"]
        self.assertIn("Second", [c["text"] for c in reply["content"]], "the user can go on in the chat")

    def test_task_can_stay_quiet(self):
        task = self.task(always=False)
        self.make_due(task)
        self.assertIn(tasks.QUIET, self.run_tasks("Price is 290")[0])
        told = self.get("/tasks")["tasks"][0]["told"]
        self.make_due(task)
        self.assertIn("Price is 290", self.run_tasks(tasks.QUIET)[0], "it knows what it told before")
        listed = self.get("/tasks")["tasks"][0]
        self.assertEqual((listed["result"], listed["told"]), ("quiet", told))
        self.assertEqual(len(self.store.messages(listed["chat"])), 2)

    def test_failed_task_always_tells_and_goes_on(self):
        self.make_due(self.task(always=False))
        self.assertEqual(len(self.run_tasks(KeyError("x"))), 1)
        listed = self.get("/tasks")["tasks"][0]
        self.assertEqual((listed["result"], listed["notice"], listed["active"], listed["chat"]), ("failed", "", True, None))
        self.assertIsNotNone(listed["told"])

    def test_task_that_runs_once_turns_off(self):
        self.make_due(self.task(kind="once"))
        self.run_tasks("Done")
        self.assertFalse(self.get("/tasks")["tasks"][0]["active"])
        self.assertIsNone(self.get("/tasks")["check"])

    def test_task_can_be_tried_now(self):
        task = self.task(active=False, always=False)
        self.assertEqual(self.status(f"/tasks/{task['id']}/run", {}), 200)
        self.assertTrue(self.get("/tasks")["tasks"][0]["running"])
        self.assertEqual(self.get("/tasks")["check"], tasks.CHECK_MARGIN)
        self.assertEqual(len(self.run_tasks(tasks.QUIET)), 1)
        listed = self.get("/tasks")["tasks"][0]
        self.assertEqual((listed["running"], listed["next"], listed["notice"]), (False, task["next"], None))
        self.assertIsNotNone(listed["told"], "the user is waiting for it")
        self.assertEqual(self.status("/tasks/99/run", {}), 404)

    def test_task_is_changed_and_deleted(self):
        task = self.task()
        changed = self.task(id=task["id"], name="Other", active=False)
        self.assertEqual((changed["id"], changed["name"], changed["active"]), (task["id"], "Other", False))
        self.assertEqual(self.status(f"/tasks/{task['id']}", method="DELETE"), 200)
        self.assertEqual(self.status(f"/tasks/{task['id']}", method="DELETE"), 404)
        self.assertEqual(self.get("/tasks")["tasks"], [])

    def test_task_deleted_while_it_runs_leaves_nothing(self):
        task = self.task()
        self.make_due(task)
        with patch.object(Claude, "answer", lambda *_: (self.store.delete_task(task["id"]) and "Late", None)):
            self.server.tasks.step()
        self.assertEqual(self.store.chats(), [])

    def test_deleting_its_chat_keeps_the_task(self):
        task = self.task()
        for _ in range(2):
            self.make_due(task)
            self.run_tasks("Hi")
            chat = self.get("/tasks")["tasks"][0]["chat"]
            self.assertEqual(self.status(f"/chats/{chat}", method="DELETE"), 200)
        self.assertIsNone(self.get("/tasks")["tasks"][0]["chat"])

    def test_bad_tasks_are_refused(self):
        for wrong in ({"name": " "}, {"what": 3}, {"kind": "weekly"}, {"time": "24:00"}, {"time": "8:00"}, {"days": [7]},
                      {"days": None}, {"kind": "days"}, {"active": 1}, {"id": "1"}):
            with self.assertRaises(HTTPError, msg=wrong) as raised:
                self.task(**wrong)
            self.assertEqual(raised.exception.code, 400)
            raised.exception.close()
        for path, method in (("/tasks", "GET"), ("/tasks/1", "DELETE")):
            self.assertEqual(self.status(path, token="other", method=method), 401)
        self.assertEqual(self.status("/tasks/1/run", {}, "other"), 401)

    def test_next_time(self):
        def after(now, **task):
            found = tasks.next_time({"time": "08:00", "days": [], **task}, datetime.fromisoformat(now).timestamp())
            return f"{datetime.fromtimestamp(found):%Y-%m-%d %H:%M}"

        sunday = "2026-12-27T08:00"
        self.assertEqual(after("2026-12-27T07:59", kind="daily"), "2026-12-27 08:00")
        self.assertEqual(after(sunday, kind="once"), "2026-12-28 08:00")
        self.assertEqual(after(sunday, kind="days", days=[6]), "2027-01-03 08:00")
        self.assertEqual(after(sunday, kind="days", days=[0, 3]), "2026-12-28 08:00")
        self.assertEqual(after("2026-12-27T08:20", kind="hourly"), "2026-12-27 09:00")

    def test_old_results_of_a_task_are_not_sent_again(self):
        old = [{"role": role, "text": str(index)} for index in range(30) for role in ("task", "assistant")]
        self.assertEqual((len(recent(old)), recent(old)[0]["text"]), (20, "20"))
        self.assertEqual(recent(old[:4]), old[:4])


class LimitTextTest(unittest.TestCase):
    def test_reads_claudes_usage_limit(self):
        from claude import limit_seconds
        self.assertIsNone(limit_seconds("No answer"))
        self.assertIsNone(limit_seconds("connection refused"))
        self.assertEqual(limit_seconds("Claude AI usage limit reached"), 0)
        self.assertAlmostEqual(limit_seconds(f"Claude AI usage limit reached|{int(time.time()) + 7200}"), 7200, delta=5)
        self.assertEqual(limit_seconds(f"usage limit reached|{int(time.time()) - 100}"), 0, "a past reset is now")


if __name__ == "__main__":
    unittest.main()
