import base64
import json
import shutil
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import patch
from urllib.request import Request, urlopen

import gateway
import opencode
from opencode import OpenCode, prompt, public_address
from provider import LimitError, ProviderError, Turn
from store import Store

# Stands in for the box: does what the last line of the prompt says.
FAKE = """
import json, sys, time
def say(kind, **more): print(json.dumps({"type": kind, **more}), flush=True)
def text(step, words): say("text", part={"messageID": step, "text": words})
if sys.argv[1] == "models":
    print("opencode/seer-1-free\\nopencode/new-free\\nopencode/judge-free\\nopencode/paid")
    sys.exit()
asked = sys.stdin.read()
last = asked.splitlines()[-1]
if last in ("limit", "retry"):
    say("error", error={"type": "provider.free-limit", "message": "no quota", "retryAfterMs": 4486000})
if last in ("limit", "nothing"):
    sys.exit(1)
text("1", "Looking")
if last == "wait":
    time.sleep(20)
say("step_finish", part={})
text("2", json.dumps({"model": sys.argv[1], "files": sys.argv[2:], "asked": asked}))
"""
FREE = {"type": "chat", "cost": {"text": {"input": {"price": 0}, "output": {"price": 0}}}}
KNOWN = {
    "new-free": {**FREE, "name": "New Free", "modalities": {"input": ["text"]}},
    "seer-1-free": {**FREE, "name": "Seer 1 Free", "modalities": {"input": ["text", "image/png"]}},
    "elsewhere-free": {**FREE, "name": "Not offered here"},
    "judge-free": {**FREE, "name": "Not for chats", "type": "decision"},
    "paid": {**FREE, "name": "Paid", "cost": {"text": {"input": {"price": 1}, "output": {"price": 2}}}},
}
PHOTO = {"name": "a.jpg", "type": "image/jpeg", "data": base64.b64encode(b"photo").decode()}


def said(text, role="user", attachment=None):
    return {"role": role, "text": text, "attachment": attachment}


class OpenCodeTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        script = self.folder / "fake.py"
        script.write_text(FAKE)
        self.command = [sys.executable, str(script)]
        self.provider = self.make()
        with patch("opencode.catalog", return_value=KNOWN):
            self.provider.refresh()

    def make(self):
        provider = OpenCode(self.folder / "opencode", self.command)
        self.addCleanup(provider.close)
        return provider

    def ask(self, text, model="new-free", **options):
        return self.provider.answer(Turn([], model=model, **options), [said(text)], None)[0]

    def test_lists_what_opencode_has_now(self):
        self.assertEqual(self.provider.models, {"seer-1-free": "Seer 1", "new-free": "New"})
        self.assertEqual(self.provider.photos, ("seer-1-free",))
        self.assertEqual(self.make().models, self.provider.models, "a restart keeps the list")
        with patch("opencode.catalog", side_effect=OSError), self.assertRaises(OSError):
            self.provider.refresh()
        self.assertEqual(len(self.provider.models), 2, "a failure keeps the list")
        with patch("opencode.catalog", return_value={"new-free": KNOWN["new-free"]}):
            self.provider.refresh()
        self.assertEqual(self.provider.models, {"new-free": "New"}, "what they no longer offer goes away")

    def test_answers_with_the_last_step(self):
        turn = Turn([], model="new-free", is_streamed=True)
        reply, state = self.provider.answer(turn, [said("first"), said("reply", "assistant"), said("hi", attachment=PHOTO)], None)
        reply = json.loads(reply)
        self.assertEqual((reply["model"], reply["files"], state), ("new-free", ["file1.jpg"], None))
        self.assertIn("assistant:\nreply", reply["asked"])
        self.assertEqual(turn.events.all[0], {"delta": "Looking", "isNew": True})
        self.assertEqual([path.name for path in self.provider.folder.glob("turn-*")], [])
        self.assertEqual(self.provider.turns, {})

    def test_uses_the_first_model_by_default(self):
        self.assertEqual(json.loads(self.ask("hi", None))["model"], "seer-1-free")

    def test_tells_when_there_is_no_quota(self):
        with self.assertRaises(LimitError) as raised:
            self.ask("limit")
        self.assertEqual(raised.exception.seconds, 4486)
        self.assertIn("retry", self.ask("retry"), "OpenCode tried again by itself")
        with self.assertRaises(ProviderError):
            self.ask("nothing")

    def test_stop_keeps_what_it_said(self):
        turn = Turn([], model="new-free", is_streamed=True)
        threading.Timer(1, turn.stop).start()
        self.assertEqual(self.provider.answer(turn, [said("wait")], None)[0], "Looking")

    def test_text_files_go_in_the_prompt(self):
        file = {"name": "a.txt", "type": "text/plain", "data": base64.b64encode(b"hello").decode()}
        text, files = prompt([said("read", attachment=file)], self.folder)
        self.assertEqual((text, files), ("File a.txt:\nhello\nread", []))

    def test_gateway_lists_it_and_tells_the_limit(self):
        pairing = gateway.Pairing(self.folder)
        server = gateway.make_server([self.provider], Store(self.folder / "chats.db"), pairing, ("127.0.0.1", 0))
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        headers = {"Authorization": f"Bearer {pairing.pair(pairing.new_code())}"}

        def call(path, body=None):
            request = Request(f"http://127.0.0.1:{server.server_port}{path}", body and json.dumps(body).encode(), headers)
            with urlopen(request) as response:
                return [json.loads(line) for line in response if line.strip()][-1]

        listed = call("/state")["providers"][0]
        self.assertTrue(listed["isFree"])
        self.assertEqual(listed["models"][0], {"id": "seer-1-free", "name": "Seer 1", "photos": True})
        self.assertEqual(call("/message", {"text": "limit", "model": "new-free"})["limit"], 4486)
        self.provider.show({})
        self.assertEqual(call("/state")["providers"], [])

    def test_only_public_addresses(self):
        for host in ("127.0.0.1", "192.168.1.1", "100.100.1.1", "169.254.169.254", "localhost", "::1"):
            self.assertIsNone(public_address(host), host)
        self.assertEqual(public_address("1.1.1.1"), "1.1.1.1")

    def test_work_mode_opens_the_server_only_when_on(self):
        def command_for(work):
            provider = OpenCode(self.folder / ("w" if work else "b"), work=work)
            self.addCleanup(provider.close)
            turn = self.folder / ("wt" if work else "bt")
            turn.mkdir()
            (turn / "data").mkdir()
            with provider.boxed(turn, turn / "data", "secret") as command:
                return command, (turn / "AGENTS.md").read_text(), json.loads((turn / "opencode.json").read_text())

        off, off_agents, off_config = command_for(False)
        self.assertIn("--unshare-all", off)
        self.assertIn("empty box", off_agents)
        self.assertEqual(off_config["mcp"]["phone"]["url"], "http://phone.invalid/mcp")

        on, on_agents, on_config = command_for(True)
        self.assertNotIn("--unshare-all", on)
        self.assertNotIn("--unshare-net", on)
        self.assertIn("home server", on_agents)
        self.assertIn("127.0.0.1", on_config["mcp"]["phone"]["url"])

    @unittest.skipUnless(shutil.which("bwrap"), "needs bubblewrap")
    def test_box_has_nothing_of_the_server(self):
        secret = self.folder / "secret.txt"
        secret.write_text("secret")
        port = self.provider.tool_server.server_port
        script = (
            f"cat {secret} ~/.ssh/* {Path.home()}/.bashrc; ls {Path.home()}; echo $LEAK; "
            f"curl -s -m 3 http://127.0.0.1:{port}/ && echo reached; "
            f"touch /home/work/x /usr/x && echo wrote; ls /home/work; tail -n +3 /proc/net/dev | wc -l"
        )
        folder = self.folder / "turn"
        folder.mkdir()
        (folder / "data").mkdir()
        self.provider.command = None
        with patch("opencode.program", return_value="/usr/bin/true"), patch.dict("os.environ", LEAK="leaked"), \
                self.provider.boxed(folder, folder / "data", None) as command:
            ran = subprocess.run([*command[:-2], "sh", "-c", script], capture_output=True, text=True, timeout=20)
        self.assertEqual(ran.stdout.split(), ["1"], ran.stderr)


if __name__ == "__main__":
    unittest.main()
