"""Chats, kept on the server so that any provider can continue them."""

import json
import sqlite3
import time
from contextlib import closing

SCHEMA = """
CREATE TABLE IF NOT EXISTS chats (
    id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, updated REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS messages (
    id INTEGER PRIMARY KEY, chat INTEGER NOT NULL REFERENCES chats ON DELETE CASCADE, role TEXT NOT NULL,
    text TEXT NOT NULL, attachment TEXT, provider TEXT, senses TEXT NOT NULL DEFAULT '[]'
);
CREATE INDEX IF NOT EXISTS messages_chat ON messages (chat);
CREATE TABLE IF NOT EXISTS states (
    chat INTEGER NOT NULL REFERENCES chats ON DELETE CASCADE, provider TEXT NOT NULL, state TEXT NOT NULL,
    PRIMARY KEY (chat, provider)
);
CREATE TABLE IF NOT EXISTS tasks (
    id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, what TEXT NOT NULL, kind TEXT NOT NULL, time TEXT NOT NULL,
    days TEXT NOT NULL, always INTEGER NOT NULL, active INTEGER NOT NULL, next REAL NOT NULL,
    chat INTEGER REFERENCES chats ON DELETE SET NULL, ran REAL, result TEXT, notice TEXT, told REAL, sends TEXT NOT NULL DEFAULT 'auto', unmailed REAL
);
CREATE TABLE IF NOT EXISTS providers (
    id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, url TEXT NOT NULL, key TEXT NOT NULL, model TEXT NOT NULL
);
"""


class Store:
    def __init__(self, path):
        self.path = path
        with closing(self.connect()) as db:
            db.executescript(SCHEMA)
            if "sends" not in [row["name"] for row in db.execute("PRAGMA table_info(tasks)")]:
                # Together, so that a restart in the middle cannot leave half of it.
                db.executescript("""BEGIN;
                    ALTER TABLE tasks ADD COLUMN sends TEXT NOT NULL DEFAULT 'auto';
                    ALTER TABLE tasks ADD COLUMN unmailed REAL;
                    UPDATE tasks SET sends = 'both';
                    COMMIT;""")

    def connect(self):
        db = sqlite3.connect(self.path)
        db.execute("PRAGMA foreign_keys = ON")
        db.row_factory = sqlite3.Row
        return db

    def chats(self):
        with closing(self.connect()) as db:
            return [dict(row) for row in db.execute("SELECT id, title, updated FROM chats ORDER BY updated DESC")]

    def messages(self, chat):
        """None if the chat does not exist."""
        with closing(self.connect()) as db:
            if not db.execute("SELECT 1 FROM chats WHERE id = ?", (chat,)).fetchone():
                return None
            rows = db.execute(
                "SELECT role, text, attachment, provider, senses FROM messages WHERE chat = ? ORDER BY id", (chat,)
            )
            return [{
                **dict(row),
                "attachment": json.loads(row["attachment"]) if row["attachment"] else None,
                "senses": json.loads(row["senses"]),
            } for row in rows]

    def state(self, chat, provider):
        with closing(self.connect()) as db:
            row = db.execute("SELECT state FROM states WHERE chat = ? AND provider = ?", (chat, provider)).fetchone()
            return row["state"] if row else None

    def save(self, chat, messages, provider, state, title=None):
        """Adds the messages, to a new chat if `chat` is None. Returns the chat."""
        with closing(self.connect()) as db, db:
            now = time.time()
            if chat is None:
                title = title or " ".join(messages[0]["text"].split())[:60]
                chat = db.execute("INSERT INTO chats (title, updated) VALUES (?, ?)", (title, now)).lastrowid
            else:
                db.execute("UPDATE chats SET updated = ? WHERE id = ?", (now, chat))
            insert = "INSERT INTO messages (chat, role, text, attachment, provider, senses) VALUES (?, ?, ?, ?, ?, ?)"
            for message in messages:
                attachment = json.dumps(message["attachment"]) if message["attachment"] else None
                author = provider if message["role"] == "assistant" else None
                senses = json.dumps(message.get("senses", []))
                db.execute(insert, (chat, message["role"], message["text"], attachment, author, senses))
            db.execute("DELETE FROM states WHERE chat = ? AND provider = ?", (chat, provider))
            if state is not None:
                db.execute("INSERT INTO states VALUES (?, ?, ?)", (chat, provider, state))
            return dict(db.execute("SELECT id, title, updated FROM chats WHERE id = ?", (chat,)).fetchone())

    def states(self, chat):
        """What each provider keeps of the chat, by its id."""
        with closing(self.connect()) as db:
            return dict(map(tuple, db.execute("SELECT provider, state FROM states WHERE chat = ?", (chat,))))

    def unused(self, before):
        """The chats without messages since `before`, except those of the tasks."""
        with closing(self.connect()) as db:
            return [row["id"] for row in db.execute(
                "SELECT id FROM chats WHERE updated < ? AND id NOT IN (SELECT chat FROM tasks WHERE chat IS NOT NULL)", (before,)
            )]

    def delete(self, chat):
        with closing(self.connect()) as db, db:
            return db.execute("DELETE FROM chats WHERE id = ?", (chat,)).rowcount > 0

    def providers(self):
        """Those that the user added, with their keys."""
        with closing(self.connect()) as db:
            return [dict(row) for row in db.execute("SELECT * FROM providers ORDER BY id")]

    def add_provider(self, values):
        with closing(self.connect()) as db, db:
            added = db.execute("INSERT INTO providers (name, url, key, model) VALUES (:name, :url, :key, :model)", values)
            return {"id": added.lastrowid, **values}

    def delete_provider(self, provider):
        with closing(self.connect()) as db, db:
            return db.execute("DELETE FROM providers WHERE id = ?", (provider,)).rowcount > 0

    def tasks(self):
        """`notice` is what the last notification says: "" if the task failed, None if there was nothing to tell."""
        with closing(self.connect()) as db:
            return [{
                **dict(row), "days": json.loads(row["days"]), "always": bool(row["always"]), "active": bool(row["active"]),
            } for row in db.execute("SELECT * FROM tasks ORDER BY id")]

    def task(self, task):
        return next((found for found in self.tasks() if found["id"] == task), None)

    def save_task(self, task, values):
        """Creates it if `task` is None. None if it does not exist."""
        values = {**values, "days": json.dumps(values["days"])}
        if task is not None:
            self.update_task(task, **values)
        else:
            marks = ", ".join("?" * len(values))
            with closing(self.connect()) as db, db:
                task = db.execute(f"INSERT INTO tasks ({', '.join(values)}) VALUES ({marks})", (*values.values(),)).lastrowid
        return self.task(task)

    def update_task(self, task, **values):
        with closing(self.connect()) as db, db:
            changes = ", ".join(f"{name} = ?" for name in values)
            db.execute(f"UPDATE tasks SET {changes} WHERE id = ?", (*values.values(), task))

    def save_run(self, task, started, reply, provider, notice):
        """Adds a result to the chat of the task. The message with role "task" only says when it started."""
        found = self.task(task)
        if not found:  # Deleted while it ran.
            return
        messages = [{"role": role, "text": text, "attachment": None} for role, text in (("task", started), ("assistant", reply))]
        chat = self.save(found["chat"], messages, provider, None, found["name"])["id"]
        now = time.time()
        self.update_task(task, chat=chat, ran=now, result="ok", notice=notice, told=now)

    def delete_task(self, task):
        """Its chat stays."""
        with closing(self.connect()) as db, db:
            return db.execute("DELETE FROM tasks WHERE id = ?", (task,)).rowcount > 0
