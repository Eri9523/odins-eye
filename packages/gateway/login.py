"""Signs Claude Code in from the phone. The account's password only goes to Claude's own page, in the phone's browser."""

import json
import os
import re
import subprocess
import threading
from datetime import datetime

from claude import stop

START_SECONDS = 20
CODE_SECONDS = 25  # The phone waits 30.
MAX_SECONDS = 900  # How long the user can take to come back with the code.


class Login:
    """One attempt at a time. Claude Code keeps the earlier session until a new one works."""

    def __init__(self, command=("claude",)):
        self.command = command
        self.process = None
        self.lock = threading.Lock()

    def status(self):
        """Whether there is a session and when it ends, in seconds. None if unknown."""
        try:
            done = subprocess.run([*self.command, "auth", "status"], capture_output=True, encoding="utf-8", timeout=5)
            status = json.loads(done.stdout)
            expires = status.get("loginExpiresAt")
            return {"isIn": status["loggedIn"] is True, "expires": datetime.fromisoformat(expires).timestamp() if expires else None}
        except (OSError, subprocess.SubprocessError, ValueError, LookupError, TypeError, AttributeError) as error:
            print(f"The session of Claude is unknown: {type(error).__name__}", flush=True)
            return None

    def start(self):
        """The page where the user signs in, or None. It gives them a code for `finish`."""
        with self.lock:
            self._stop()
            environment = {**os.environ, "BROWSER": "true"}  # Nobody is in front of the server.
            try:
                self.process = subprocess.Popen(
                    [*self.command, "auth", "login", "--claudeai"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                    stderr=subprocess.STDOUT, encoding="utf-8", errors="replace", env=environment, start_new_session=True,
                )
            except OSError:
                return None
            limit = self._limit(START_SECONDS)
            try:
                for line in self.process.stdout:
                    if found := re.search(r"https://\S+", line):
                        self._limit(MAX_SECONDS)
                        return found[0]
            finally:
                limit.cancel()
            self._stop()
            return None

    def finish(self, code):
        """Whether the code was right. After a wrong one the user has to start again."""
        with self.lock:
            process = self.process
            if not process or process.poll() is not None or not re.fullmatch(r"[!-~]{1,2000}", code):
                return False
            try:
                process.communicate(code + "\n", timeout=CODE_SECONDS)
                return process.returncode == 0
            except (OSError, subprocess.TimeoutExpired):
                return False
            finally:
                self._stop()

    def _limit(self, seconds):
        timer = threading.Timer(seconds, stop, [self.process])
        timer.daemon = True
        timer.start()
        return timer

    def _stop(self):
        if self.process:
            stop(self.process)
            self.process.wait()
            self.process.stdin.close()
            self.process.stdout.close()
            self.process = None
