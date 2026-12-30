"""Tasks that the server runs at their time, without the phone. They can only use the web."""

import re
import threading
import time
from datetime import datetime, timedelta

from mail import FAILED
from provider import Turn

KINDS = ("once", "hourly", "daily", "days")
SENDS = ("auto", "notification", "email", "both")
POLL_SECONDS = 20
TASK_TIMEOUT = 600
CHECK_MARGIN = 60  # How long the phone waits after a task starts to ask for its result.
MAIL_WAIT = 180  # How long the phone has to get a result before it is emailed. More than CHECK_MARGIN.
MAX_NOTICE = 200
QUIET = "NOTHING_TO_TELL"
FIELDS = ("name", "what", "kind", "time", "days", "always", "active")


def is_task(body):
    days = body.get("days")
    return (
        all(isinstance(body.get(key), str) and 0 < len(body[key].strip()) <= size for key, size in (("name", 100), ("what", 4000)))
        and body.get("kind") in KINDS
        and isinstance(body.get("time"), str) and re.fullmatch(r"([01]\d|2[0-3]):[0-5]\d", body["time"]) is not None
        and isinstance(days, list) and all(type(day) is int and 0 <= day <= 6 for day in days)
        and (body["kind"] != "days" or days != [])
        and all(isinstance(body.get(key), bool) for key in ("always", "active"))
        and body.get("sends", "auto") in SENDS
        and type(body.get("id")) in (int, type(None))
    )


def next_time(task, now):
    """The first time after `now`. Monday is day 0."""
    # shortcut: uses the server's time zone, store the phone's with each task if it has to follow the user on trips.
    if task["kind"] == "hourly":
        return (now // 3600 + 1) * 3600
    hour, minute = map(int, task["time"].split(":"))
    today = datetime.fromtimestamp(now).replace(hour=hour, minute=minute, second=0, microsecond=0)
    for offset in range(8):
        day = today + timedelta(days=offset)
        if day.timestamp() > now and (task["kind"] != "days" or day.weekday() in task["days"]):
            return day.timestamp()


def prompt(task, now):
    rules = [
        f"This is the scheduled task «{task['name']}». Now it is {datetime.fromtimestamp(now):%A %Y-%m-%d %H:%M}.",
        "The user is not here: do not ask anything. You only have the web, not the phone nor the server.",
        "Answer in the language of the task. Start with one plain sentence that says the most important thing, because a "
        "notification shows it.",
        "If you could not find out what the task needs, say so.",
    ]
    if not task["always"]:
        rules.append(f"The user only wants to know if there is something to tell. If there is not, answer only {QUIET}.")
        if task["notice"]:
            told = f"{datetime.fromtimestamp(task['told']):%Y-%m-%d %H:%M}"
            rules.append(f"On {told} you told the user: «{task['notice']}». Do not repeat it if nothing has changed.")
    return "\n".join(rules) + f"\n\nThe task:\n{task['what']}"


def first_line(reply):
    lines = (re.sub(r"[*_`#>]+", "", line).strip() for line in reply.splitlines())
    line = next(filter(None, lines), "")
    return line if len(line) <= MAX_NOTICE else line[:MAX_NOTICE - 1].rstrip() + "…"


def is_silent(task):
    """Only emailed. Not if the email failed or the user tried a task that had nothing to tell."""
    return task["sends"] == "email" and task["notice"] is not None and task["unmailed"] != task["told"]


class Tasks:
    """Runs one task at a time."""

    def __init__(self, store, provider):
        self.store = store
        self.provider = provider
        self.mail = None  # Called with a subject and a text. Says if it was sent.
        self.seen = 0  # When the phone last asked for the results.
        self.asked = []  # Tasks that the user wants to try now.
        self.running = None
        self.changed = threading.Condition()

    def start(self):
        threading.Thread(target=self.loop, daemon=True).start()

    def loop(self):
        while True:
            try:
                if self.step():
                    continue
            except Exception as error:  # The other tasks must go on.
                print(f"Tasks failed: {error!r}", flush=True)
            with self.changed:
                self.changed.wait_for(lambda: self.asked, POLL_SECONDS)

    def step(self):
        """Runs the next task that is due. False if there is none."""
        with self.changed:
            tasks = {task["id"]: task for task in self.store.tasks()}
            trial = self.asked.pop(0) if self.asked else None
            due = [task for task in tasks.values() if task["active"] and task["next"] <= time.time()]
            task = tasks.get(trial) if trial else min(due, key=lambda task: task["next"], default=None)
            if not task:
                return trial is not None
            self.running = task["id"]
        try:
            self.run(task, trial is not None)
        finally:
            self.running = None
        return True

    def run(self, task, is_trial):
        started = time.time()
        if not is_trial:
            # Before running, so that nothing can make it run again and again.
            once = task["kind"] == "once"
            self.store.update_task(task["id"], next=next_time(task, started), **({"active": False} if once else {}))
        turn = Turn([])
        limit = threading.Timer(TASK_TIMEOUT, turn.close)
        limit.daemon = True
        limit.start()
        try:
            message = {"role": "user", "text": prompt(task, started), "attachment": None}
            reply, _ = self.provider.answer(turn, [message], None)
            if not reply.strip():
                raise ValueError("Empty reply")
        except Exception as error:
            print(f"Task {task['id']} failed: {error!r}", flush=True)
            now = time.time()
            self.store.update_task(task["id"], ran=now, result="failed", notice="", told=now)
            self.tell(task, FAILED)
            return
        finally:
            limit.cancel()
            turn.close()
        if QUIET in reply and not task["always"]:
            quiet = {"told": time.time(), "notice": None} if is_trial else {}
            self.store.update_task(task["id"], ran=time.time(), result="quiet", **quiet)
            return
        self.store.save_run(task["id"], f"{datetime.fromtimestamp(started):%Y-%m-%dT%H:%M}", reply, self.provider.id, first_line(reply))
        self.tell(task, reply)

    def tell(self, task, text):
        """Emails the result, if its task says so. The phone asks for it by itself."""
        task = self.store.task(task["id"])
        if not task or task["sends"] == "notification":  # Or deleted while it ran.
            return
        if task["sends"] != "auto":
            return self.send(task, text)
        # shortcut: a restart in these minutes loses the email, store it if that matters. The phone still gets the result.
        late = threading.Timer(MAIL_WAIT, self.send_late, (task, text))
        late.daemon = True
        late.start()

    def send_late(self, task, text):
        if self.seen < task["told"] and self.store.task(task["id"]):
            self.send(task, text)

    def send(self, task, text):
        try:
            is_sent = self.mail is not None and self.mail(task["name"], text)
        except Exception as error:
            print(f"Mail of task {task['id']} failed: {error!r}", flush=True)
            is_sent = False
        if not is_sent and task["sends"] == "email":  # Then the phone has to tell it.
            now = time.time()
            self.store.update_task(task["id"], told=now, unmailed=now)

    def save(self, body):
        """Creates or changes a task. None if it does not exist."""
        task = {key: body[key] for key in FIELDS}
        if "sends" in body:  # Older apps do not know it.
            task["sends"] = body["sends"]
        return self.store.save_task(body.get("id"), {**task, "next": next_time(task, time.time())})

    def try_now(self, task):
        with self.changed:
            if not self.store.task(task):
                return False
            if task not in self.asked:
                self.asked.append(task)
            self.changed.notify_all()
            return True

    def listed(self):
        """`check` is in how many seconds the phone should ask again, because there may be something new. It does not
        notify the `silent` ones."""
        self.seen = time.time()  # Before reading them, so that a result that comes now counts as not seen.
        with self.changed:
            busy = {self.running, *self.asked}
            tasks = [{**task, "running": task["id"] in busy, "silent": is_silent(task)} for task in self.store.tasks()]
        waits = [task["next"] - time.time() for task in tasks if task["active"]]
        if busy != {None}:
            waits.append(0)
        return {"tasks": tasks, "check": max(0, int(min(waits))) + CHECK_MARGIN if waits else None}
