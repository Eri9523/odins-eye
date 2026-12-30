import sqlite3
import tempfile
import time
import unittest
from contextlib import closing
from pathlib import Path
from unittest.mock import patch

import mail
from provider import Provider
from store import SCHEMA, Store
from tasks import QUIET, Tasks, is_task

TASK = {"name": "News", "what": "Tell me", "kind": "daily", "time": "08:00", "days": [], "always": False, "active": True, "sends": "both"}


class Fixed(Provider):
    id = name = "fixed"

    def answer(self, turn, messages, state):
        if isinstance(self.reply, Exception):
            raise self.reply
        return self.reply, None


class MailTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.file = Path(folder.name, "mail.env")
        self.store = Store(Path(folder.name, "chats.db"))
        self.provider = Fixed()
        self.tasks = Tasks(self.store, self.provider)
        self.sent = []
        self.tasks.mail = lambda *message: self.sent.append(message) or True

    def run_task(self, reply, **changes):
        self.provider.reply = reply
        task = self.tasks.save({**TASK, **changes})
        self.store.update_task(task["id"], next=time.time() - 1)
        self.assertTrue(self.tasks.step())
        return self.store.task(task["id"])

    def test_result_and_failure_are_mailed(self):
        self.run_task("Down 3%\nDetails")
        self.run_task(KeyError("private detail"))
        self.assertEqual(self.sent, [("News", "Down 3%\nDetails"), ("News", mail.FAILED)])

    def test_nothing_to_tell_is_not_mailed(self):
        self.run_task(QUIET)
        self.assertEqual(self.sent, [])

    def test_deleted_task_is_not_mailed(self):
        def answer(*_):
            self.store.delete_task(1)
            return "Late", None

        with patch.object(Fixed, "answer", answer):
            self.run_task("")
        self.assertEqual(self.sent, [])

    def test_task_keeps_its_result_if_the_mail_fails(self):
        with patch.object(self.tasks, "mail", side_effect=OSError("offline")):
            self.assertEqual(self.run_task("Down 3%")["result"], "ok")

    def test_automatic_mails_only_what_the_phone_did_not_get(self):
        for is_connected, sent in ((True, []), (False, [("News", "Down 3%")])):
            with patch("tasks.threading.Timer") as timer:
                self.run_task("Down 3%", sends="auto")
            self.assertEqual(self.sent, [], "it waits for the phone first")
            if is_connected:
                self.tasks.listed()
            late, arguments = timer.call_args.args[1:]
            late(*arguments)
            self.assertEqual(self.sent, sent)

    def test_only_notification_is_not_mailed(self):
        self.run_task("Down 3%", sends="notification")
        self.assertEqual(self.sent, [])

    def test_only_email_is_silent_on_the_phone_unless_the_mail_fails(self):
        def last():
            return self.tasks.listed()["tasks"][-1]

        self.run_task("Down 3%", sends="email")
        self.assertTrue(last()["silent"])
        for broken in ({"side_effect": OSError("offline")}, {"return_value": False}):
            with patch.object(self.tasks, "mail", **broken):
                self.run_task("Down 3%", sends="email")
            self.assertFalse(last()["silent"])

    def test_older_app_keeps_the_choice(self):
        old = {key: value for key, value in TASK.items() if key != "sends"}
        self.assertTrue(is_task(old))
        self.assertFalse(is_task({**TASK, "sends": "sms"}))
        self.assertEqual(self.tasks.save(old)["sends"], "auto")
        task = self.tasks.save(TASK)
        self.assertEqual(self.tasks.save({**old, "id": task["id"]})["sends"], "both")

    def test_tasks_from_before_the_choice_go_on_sending_both(self):
        path = self.file.with_name("old.db")
        with closing(sqlite3.connect(path)) as db, db:
            db.executescript(SCHEMA.replace(", sends TEXT NOT NULL DEFAULT 'auto', unmailed REAL", ""))
            self.assertNotIn("sends", [row[1] for row in db.execute("PRAGMA table_info(tasks)")])
            db.execute("INSERT INTO tasks (name, what, kind, time, days, always, active, next) VALUES ('a', 'b', 'daily', '08:00', '[]', 1, 1, 0)")
        for _ in range(2):
            self.assertEqual(Store(path).task(1)["sends"], "both")

    def test_mail_goes_only_from_the_account_to_itself(self):
        self.file.write_text("GMAIL_APP_PASSWORD=abcd efgh\nGMAIL_USER=me@example.com\n")
        with patch("smtplib.SMTP_SSL") as smtp:
            self.assertTrue(mail.send(self.file, "News\nBcc: other@example.com", "¡Hola!"))
        server = smtp.return_value.__enter__.return_value
        server.login.assert_called_once_with("me@example.com", "abcd efgh")
        message = server.send_message.call_args.args[0]
        self.assertEqual((message["From"], message["To"], message["Bcc"]), ("me@example.com", "me@example.com", None))
        self.assertEqual(message.get_content().strip(), "¡Hola!")

    def test_without_an_account_nothing_is_sent(self):
        with patch("smtplib.SMTP_SSL") as smtp:
            self.assertFalse(mail.send(self.file, "News", "Hi"))
        smtp.assert_not_called()


if __name__ == "__main__":
    unittest.main()
