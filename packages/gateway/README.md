# gateway

Python service between the phone and the model providers. It uses only the standard library.

It listens with TLS on the server's Tailscale address and keeps the chats, with their photos and files, in
`chats.db`. The model's only tools are the ones the phone sends with each message; with the
"Work on your server" sense on, it is also Claude Code on this server, and the phone approves every command, edit and
web page it opens. It can also show a PNG or JPEG file of the server in the chat (`show_image`), which needs no approval: only the user sees it. Any model can make a page, or artifact (`show_page`), show the steps of its work (`show_steps`) and leave options under its answer (`ask_choice`). In auto mode, Claude Code's own auto mode decides instead. Its commands reach
devices near the phone through a SOCKS5 proxy (`tunnel.py`). Secrets are not built yet. See [the design](../../docs/design.md).

| Request | Purpose |
|---|---|
| `POST /pair` | Swap a one-time code for a token. |
| `GET /state` | List the providers, with their models (`photos` if they see them), efforts and default model (once a new chat has shown it), the chats, and the answers in progress (`working`), for an app that started again. |
| `POST /login` | Start to sign Claude in. The answer is the `url` of the page that gives the user a code. |
| `POST /login/code` | Finish it with the `code`. 403 if it is wrong, and then it has to start again. |
| `GET /app/VERSION` | Download the app. Only the newest version, which is `app` in `/state`. |
| `GET /chats/ID`, `DELETE /chats/ID` | Read or delete a chat, also from the sessions of Claude Code. |
| `POST /message` | Send a message, a `turn` id of the phone's choice, its chat, the provider, its model and effort (optional) and the available tools. The answer is one JSON object per line: `call`s for the phone, with `stream` the text as it is written (`delta`; `isNew` starts it again), earlier replies as `part`, with `show` the pages and pictures that the model makes (`show`, with a `caption`), with `live` its `steps` (and the `current` one) and what it is `doing`, then a `reply` (with `live`, maybe a `choice` for the user) or an `error`, with `limit` if there is no quota left or `signIn` if the session of Claude ended. Blank lines keep it alive. With `keep`, the answer goes on if the phone disconnects. Several chats can be answered at once. 409 if this chat is already being answered or there are too many. |
| `POST /events` | Follow a kept `turn` again, `from` the number of events already received. Finished ones are kept for 12 hours. 404 if it is unknown. |
| `POST /more` | Send another message to a `turn` while the model works. 404 if it came too late. With an `id`, a repeated one is taken once. |
| `POST /stop` | Stop a `turn`. The chat keeps what it said so far. |
| `GET /tasks` | List the scheduled tasks, with their last result, and in how many seconds to `check` again. Also the newest `app` and its `news`. |
| `POST /weather` | Whether it rains (`sky`: `rain`, `storm` or null) and it `isDay` at a `latitude` and `longitude`. It asks Open-Meteo, with the place rounded to some 10 km. |
| `POST /tasks` | Create a task, or change the one with this `id`. |
| `POST /tasks/ID/run`, `DELETE /tasks/ID` | Try a task now, or delete it. Its chat stays. |
| `POST /providers`, `DELETE /providers/ID` | Add a server with the Anthropic API (`name`, `url`, `key`, `model`; an empty model is the first one it lists), or delete it. No answer carries the key. |
| `POST /stream/ID` | Becomes the raw connection to one device near the phone. |
| `POST /result` | Answer a `call`, with content in MCP format. |

A chat is deleted by itself after 7 days without messages (`UNUSED_SECONDS`), except the chats of the scheduled tasks.

## Scheduled tasks

`tasks.py` runs one task at a time, with the first provider and its default model. A task has only the web: neither the
phone nor the server, because nobody is there to approve. Each run starts without the earlier ones and adds its result to the chat of
the task, where the user can go on. With `always` off, a run with nothing to tell leaves no message. Times are in the server's time zone.

Each task says how to tell the user (`sends`): `notification`, `email`, `both`, or `auto`, which only sends the email if the phone has not
asked for the result in 3 minutes. If an `email` cannot be sent, the phone notifies it.

Email also arrives without Tailscale. To have it, create `~/.config/odinseye/ENV/mail.env` (mode 600, or a link to a file
like that) with `GMAIL_USER` and `GMAIL_APP_PASSWORD`, one per line. The gateway sends each result or failure from that account to itself; the
model gets neither the password nor a way to choose the address. An app password opens the whole mailbox, not only sending.

## Add a provider

A server with the Anthropic API needs no code: add it in the app, in the provider menu. Claude Code runs with that model and its own
settings folder. It has the senses and can open web pages, but cannot search the web or work on this server. Its key is kept unencrypted
in `chats.db`, which only the server's user can read. Prefer `https://`: with `http://` the key and the chats can be read on the way.

For any other API:

1. Write a subclass of `Provider` (`provider.py`). It receives the whole chat and uses the phone through `turn`.
   `claude.py` is the example.
2. Add it to `available` at the end of `gateway.py`. The first one is the default.

The app shows whatever `GET /state` lists, so it does not change. A chat can switch provider at any time; the new one
then receives the earlier messages.

## Free models

If the server has `opencode` and `bwrap` (bubblewrap), the free models of OpenCode are one more provider (`opencode.py`). The gateway asks
OpenCode for them every 10 minutes, so new ones appear and withdrawn ones go away without an update. They need no account, but share
a quota for each internet address: without it, the last event of an answer has `limit`, the seconds until the next try.

They only work in OpenCode with its own tools, a shell among them, and whoever runs the model chooses the commands. So each answer runs in
a box that is then deleted: it has no files of this server, and its only way out is a proxy that leads to the phone's tools and to public
addresses on port 443, never to the networks of the server. It gets the whole chat each time.

## Deploy

The server needs `claude` signed in (and, for the free models, `opencode` and `bwrap`), Tailscale, read access to this repository and user services that run without
a login (`loginctl enable-linger`). From a clone of this repository, in this folder:

```sh
ssh SERVER 'bash -s' -- dev < deploy.sh   # or pro
```

The same command installs and updates. Code goes to `~/odinseye/ENV`; the key, certificate, paired phone and chats go to
`~/.config/odinseye/ENV` and are kept on updates. Logs: `journalctl --user -u odinseye@ENV`.

## Pair a phone

Each environment accepts one phone. Get a code, valid for 10 minutes, and type it in the app. The new phone replaces
the previous one.

```sh
ssh SERVER 'ODINSEYE_CONFIG=~/.config/odinseye/ENV python3 ~/odinseye/ENV/packages/gateway/gateway.py pair'
```

## Test

```sh
uv run --no-project python -m unittest
```
