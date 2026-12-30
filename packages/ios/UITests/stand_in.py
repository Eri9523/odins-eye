"""The real gateway with a model that follows a script, for the interface tests. Runs the command that it gets, with the pairing code."""

import base64
import os
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parents[2] / "gateway"))
from gateway import Pairing, make_server  # noqa: E402
from provider import Provider  # noqa: E402
from store import Store  # noqa: E402

PORT = 8795
ANSWER = """The disk has **plenty of space**:

| Disk | Used | Free |
|---|---|---|
| `/` | 41 % | 270 GB |
| `/data` | 63 % | 1.4 TB |

- Nothing needs cleaning
- The next check is on Monday
"""
PAGE = "<h1 id=t>Waiting</h1><script>t.textContent='Script works';addEventListener('securitypolicyviolation',()=>t.textContent+=' alone');fetch('http://127.0.0.1:%d/state').catch(()=>0)</script>" % PORT


class Scripted(Provider):
    id, name = "claude", "Claude"
    models = {"opus": "Opus"}

    def answer(self, turn, messages, state):
        text = messages[-1]["text"]
        if "disk" in text:
            turn.progress(["Look at the disks", "Tell you"], 0)
            turn.tell_doing("server")
            if not turn.confirm("Bash: df -h"):
                return "Then I leave it.", None
            turn.progress(["Look at the disks", "Tell you"], 1)
            for word in ANSWER.split(" "):
                turn.write(word + " ")
                time.sleep(0.02)
            turn.ask("Shall I check it every week?", [
                {"title": "Yes, every Monday", "detail": "I tell you only if it fills up", "recommended": True}, {"title": "No", "detail": "", "recommended": False},
            ])
            return ANSWER, None
        if "page" in text:
            turn.show({"name": "A page", "type": "text/html", "data": base64.b64encode(PAGE.encode()).decode()}, "Here is the page")
        if "long" in text:
            time.sleep(8)
        return f"You said: {text}", None


class Added(Provider):
    is_custom = True

    def __init__(self, saved):
        self.id, self.name = f"custom{saved['id']}", saved["name"]

    def answer(self, turn, messages, state):
        if photo := messages[-1].get("attachment"):
            return f"{photo['type']} {base64.b64decode(photo['data'])[:2].hex()}", None
        return f"{self.name} answers", None


class Login:
    def status(self):
        return {"isIn": False, "expires": None}

    def start(self):
        return "https://claude.ai/oauth/authorize"

    def finish(self, code):
        return code == "right"


if __name__ == "__main__":
    folder = Path(tempfile.mkdtemp())
    pairing = Pairing(folder)
    server = make_server([Scripted()], Store(folder / "chats.db"), pairing, ("127.0.0.1", PORT), custom=Added, login=Login())
    threading.Thread(target=server.serve_forever, daemon=True).start()
    sys.exit(subprocess.run(sys.argv[1:], env={**os.environ, "TEST_RUNNER_ODINSEYE_CODE": str(pairing.new_code())}).returncode)
