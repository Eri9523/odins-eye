"""What the gateway needs from any model. Adding one means writing a Provider and listing it in gateway.py."""

import base64
import json
import queue
import secrets
import threading
import time
from abc import ABC, abstractmethod

CALL_TIMEOUT = 300  # The phone serves one chat at a time, so a call may first wait for another one.


class ProviderError(Exception):
    """The model could not answer."""


class SignInError(ProviderError):
    """The user has to sign in to their account again."""


class LimitError(ProviderError):
    """There is no quota left. `seconds` is when to try again, or 0 if unknown."""

    def __init__(self, message, seconds):
        super().__init__(message)
        self.seconds = seconds


CHOICE = "application/vnd.odinseye.choice+json"  # The attachment of an answer that ends with options to choose.

# Used by the gateway and the providers, never by the model.
INTERNAL = ("open_connection", "use_server")


class Provider(ABC):
    id: str
    name: str
    models = {}  # What the user can choose, name by id. `turn.model` and `turn.effort` hold the choice, or None.
    efforts = ()
    can_use_server = True  # If not, it never gets what is INTERNAL.
    is_custom = False  # Added by the user in the app, who can also delete it.
    is_free = False  # Its models cost nothing, and may come and go.
    photos = ()  # The ids of the models that are known to see photos.
    default_model = ""  # The name of what answers when `turn.model` is None, if known.

    @abstractmethod
    def answer(self, turn, messages, state):
        """Returns the reply and the state to receive the next time in this chat. Several chats may call it at once.

        `messages` is the whole chat, oldest first: {"role": "user"|"assistant"|"task", "text", "attachment"}, where the
        role "task" says when a scheduled task wrote what follows. The attachment is None or {"name", "type", "data"} with base64 data. The model uses the phone through
        `turn.tools` and `turn.call`. With `turn.can_use_server` it may also work on the server: `turn.confirm` asks
        the user first, and `turn.proxy` (may be None) leads to the devices near the phone. To take messages or a stop
        while it works, it calls `turn.listen`; if not, they wait until it answers. `turn.write` shows unfinished text. `state` is whatever this provider returned before in this chat, or None.
        """

    def forget(self, state):
        """Deletes what it keeps of a chat that is deleted. `state` is the last that it returned there."""

    def close(self):
        """Frees its resources when the gateway stops."""


class Events:
    """What goes to the phone, in order. It is all kept, so that a phone that lost the connection can go on."""

    def __init__(self):
        self.all = []
        self.changed = threading.Condition()

    def put(self, event):
        with self.changed:
            self.all.append(event)
            self.changed.notify_all()

    def get(self, index, timeout):
        """None if it does not come in time."""
        with self.changed:
            self.changed.wait_for(lambda: len(self.all) > index, timeout)
            return self.all[index] if len(self.all) > index else None


class Turn:
    """One user message: what goes to the phone, and the answers the model is waiting for."""

    def __init__(self, tools, is_auto=False, model=None, effort=None, is_streamed=False):
        self.offered = [tool["name"] for tool in tools]
        self.tools = [tool for tool in tools if tool["name"] not in INTERNAL]
        self.can_use_server = "use_server" in self.offered
        self.proxy = None
        self.model, self.effort = model, effort
        self.is_auto = is_auto  # The user wants to be asked only about what looks dangerous.
        self.is_streamed = is_streamed  # Older apps fail on a `delta`, so the phone has to ask for them.
        self.can_show = False  # Whether the app can show pages and pictures. Older ones cannot.
        self.is_live = False  # Whether the app can show steps, what the model is doing and choices. Older ones cannot.
        self.choice = None  # What the answer in progress asks the user to choose, as an attachment.
        self.doing = None
        self.events = Events()
        self.used = []
        self.pending = {}
        self.chat = None
        self.started = time.monotonic()
        self.is_kept = False  # Whether it goes on without the phone, which can come back for it.
        self.tunnel = None
        self.closed = False
        self.on_close = []
        self.log = []  # What this turn adds to the chat.
        self.waiting = []
        self.taken = []  # The ids of the messages that `add` took.
        self.is_stopped = False
        self.is_finished = False
        self.on_message = self.on_stop = None
        self.lock = threading.RLock()

    def listen(self, on_message, on_stop):
        """`on_message` returns whether the model will read the message in this same answer."""
        with self.lock:
            self.on_message, self.on_stop = on_message, on_stop
            if self.is_stopped and on_stop:
                on_stop()

    def add(self, message, message_id=None):
        """A message sent while the model works. False if it came too late for this turn. The phone may repeat one, with its id."""
        with self.lock:
            if message_id is not None and message_id in self.taken:
                return True
            if self.is_finished or self.is_stopped:
                return False
            if self.on_message and self.on_message(message):
                self.log.append(message)
            else:
                self.waiting.append(message)
            self.taken.append(message_id)
            return True

    def stop(self):
        with self.lock:
            self.is_stopped = True
            if self.on_stop:
                self.on_stop()
        for call_id in list(self.pending):
            self.answer(call_id, failure("The user stopped"))

    def write(self, text, is_new=False):
        """Shows text while the model writes it. `is_new` replaces what was shown. The reply still carries it all."""
        if self.is_streamed:
            self.events.put({"delta": text, "isNew": is_new})

    def show(self, attachment, caption):
        """Puts a page or a picture in the chat, as a message of the model with an attachment."""
        self.log.append({"role": "assistant", "text": caption, "attachment": attachment})
        self.events.put({"show": attachment, "caption": caption})

    def ask(self, question, options):
        """Leaves options under the answer. The one that the user taps comes as their next message."""
        data = json.dumps({"question": question, "options": options}).encode()
        self.choice = {"name": question, "type": CHOICE, "data": base64.b64encode(data).decode()}

    def progress(self, steps, current):
        """`current` is the index of the step in progress."""
        if self.is_live:
            self.events.put({"steps": steps, "current": current})

    def tell_doing(self, doing):
        if self.is_live and doing and doing != self.doing:
            self.doing = doing
            self.events.put({"doing": doing})

    def reply(self, text, choice=None):
        self.log.append({"role": "assistant", "text": text, "attachment": choice, "senses": self.used})
        self.used = []

    def next(self):
        """Moves the next waiting message to the log. False if there is none, and then no more are accepted."""
        with self.lock:
            if self.is_stopped or not self.waiting:
                self.log += self.waiting
                self.is_finished = True
                return False
            self.log.append(self.waiting.pop(0))
            return True

    def call(self, name, arguments):
        """Runs a tool on the phone. The result has MCP format."""
        if self.closed or name not in [tool["name"] for tool in self.tools]:
            return failure("This tool is not available")
        return self.ask_phone(name, arguments)

    def confirm(self, what):
        """Whether the user lets the model do this on the server."""
        return not self.ask_phone("use_server", {"what": what})["isError"]

    def ask_phone(self, name, arguments):
        if self.closed or name not in self.offered:
            return failure("The phone does not offer this")
        call_id = secrets.token_hex(8)
        answer = self.pending[call_id] = queue.Queue(1)
        self.events.put({"call": {"id": call_id, "name": name, "arguments": arguments}})
        try:
            result = answer.get(timeout=CALL_TIMEOUT)
        except queue.Empty:
            return failure("The phone did not answer")
        finally:
            self.pending.pop(call_id, None)
        if not result["isError"] and name not in self.used:
            self.used.append(name)
        return result

    def answer(self, call_id, result):
        waiting = self.pending.pop(call_id, None)
        if waiting:
            waiting.put(result)
        return waiting is not None

    def close(self):
        self.closed = True
        for action in self.on_close:
            action()
        for call_id in list(self.pending):
            self.answer(call_id, failure("The phone disconnected"))


def for_model(messages):
    """The chat as a provider gets it. Of the pictures that a model showed, only the captions; its pages go whole, to be able to change them."""
    return [as_text(message) if message["role"] == "assistant" and message["attachment"] else message for message in messages]


def as_text(message):
    attachment = message["attachment"]
    if attachment["type"].startswith("image/"):
        return {**message, "attachment": None, "text": f"[Picture shown to the user: {message['text']}]"}
    if attachment["type"] == CHOICE:
        asked = json.loads(base64.b64decode(attachment["data"]))
        options = " / ".join(option["title"] for option in asked["options"])
        return {**message, "attachment": None, "text": f"{message['text']}\n\n{asked['question']} [{options}]".strip()}
    return message


def failure(text):
    return {"content": [{"type": "text", "text": text}], "isError": True}
