# Design

## Goal

Claude runs on the home server and uses the phone as its access point to the physical world. The user talks
to the phone; Claude sees, hears, reads and acts through it.

| Role | Phone features |
|---|---|
| Eyes | Camera, screen contents |
| Ears | Microphone |
| Senses | Location, motion and other sensors, notifications, calendar, contacts, files |
| Hands | Tap, type, open apps, speak, send Android intents |
| Reach | Local network, Bluetooth, NFC, USB |

Examples: "what is this cable?", "change the DNS of this router", "open the app on this TV", "what did I
miss while driving?".

The list is open. Nothing in the protocol or the server is tied to one feature or device.

## Core idea: capabilities

Everything the phone can do is a **capability**: a name, a description, an input schema and a permission
level. The phone publishes its list when it connects, and the gateway turns each entry into a tool for
Claude. Adding a capability means adding it to the app; the protocol and the server do not change.

A capability can answer in three ways:

- **Result:** one answer, such as a photo or the current location.
- **Stream:** continuous data, such as audio or a TCP connection.
- **Event:** something the phone reports by itself, such as a new notification. Off unless subscribed.

## Architecture

```mermaid
flowchart LR
    subgraph world[Around the phone]
        senses[Camera, microphone, sensors]
        apps[Apps, screen, files]
        radios[Bluetooth, NFC, USB]
        lan[Devices on the local network]
    end
    subgraph phone[Android app]
        chat[Voice and chat]
        policy[Permissions and approvals]
        caps[Capabilities]
        tunnel[TCP tunnel]
    end
    subgraph server[Home server]
        control[Gateway: control]
        agent[Claude, isolated]
        tools[Phone tools, browser, SSH, adb]
        proxy[Gateway: SOCKS5]
    end
    chat <--> control
    policy <--> control
    caps <--> control
    control <--> agent
    agent --> tools
    tools --> control
    tools --> proxy
    proxy <--> tunnel
    caps --> senses
    caps --> apps
    caps --> radios
    tunnel --> lan
```

| Part | Responsibility |
|---|---|
| Voice and chat | Speech to text, text input, spoken replies. |
| Permissions and approvals | Decides whether each capability call runs. Shows what is active. |
| Capabilities | One small class per capability, registered in one list. |
| TCP tunnel | The network capability: connects to granted targets and copies bytes. |
| Gateway | Authenticates the phone, relays chat, publishes capabilities as tools, exposes a local SOCKS5 proxy, holds approvals and secrets. |
| Agent | Claude with a fixed set of tools. Its only network exits are the gateway and the model API. |

The tunnel lets the server's own tools (browser, SSH, `adb`) work on any device near the phone.

## Connection

The phone always connects out to the server, so it opens no ports.

**Built today:** Tailscale and plain HTTPS. The answer to a message is a stream that carries Claude's calls, and the
phone returns each result in its own request. Each tunnel connection is one more TLS connection from the phone. This
needs no libraries, but only works while a message is being answered. The [gateway](../packages/gateway) describes the requests.

**Scheduled tasks:** the server runs them without the phone, which asks for the results with an alarm.

**Planned for events:** one control WebSocket.

| Message | Direction | Purpose |
|---|---|---|
| `capabilities` | phone to server | Publish what this phone offers now. |
| `call` / `result` | both | Run one capability and return its answer. |
| `stream.open` | server to phone | Open a data WebSocket for audio or a TCP target. |
| `event` | phone to server | Something subscribed to has happened. |
| `user.message` / `agent.message` | both | The conversation. |
| `approval.request` / `approval.result` | both | Confirm one exact action. |
| `secret.request` / `secret.result` | both | Ask for a password without showing it to the model. |
| `session.end` | both | Close every stream and drop every temporary permission. |

## Example: change the router DNS

1. The user points the camera at the router and asks for the change. Claude requests a photo to identify it.
2. Claude requests network access to `192.168.1.1:443`. The user grants it on the phone.
3. A browser on the server opens the router page through SOCKS5 and the tunnel.
4. The gateway asks the phone for the password and fills it in. The model receives only "filled".
5. The agent exports a configuration backup if the router supports it, then prepares the change.
6. The phone shows the old and new values. The user approves.
7. The agent applies the change, checks it and reports.

## Security

Open scope makes control more important, not less. Photos, notifications, web pages and device names are
untrusted: any of them may contain instructions aimed at the model. The limits below must hold even if the
model is fully misled.

**Built today:** the levels Off, Ask and Allow (called Always below), set for each sense. Using an app and
reaching a device ask once per chat; server commands ask each time. The user can set any of them to Allow, or turn
on auto mode, which only asks for calls, SMS, notifications, the clipboard and what Claude Code's auto mode does not accept on the server. The agent is
not isolated on the server: it runs as the user, and approvals are the limit.

Each capability has a permission level that only the user can change, on the phone:

| Level | Behaviour | Default for |
|---|---|---|
| Off | Not published to the server. | Whatever the user turns off, or Android has not allowed |
| Ask | Each call waits for approval. | Sending, buying, deleting, installing, changing settings |
| Session | Allowed until the session ends. | Camera, microphone, screen, each network target |
| Always | Runs without asking. | Low-risk reads the user chooses, such as battery |

| Limit | Enforced by |
|---|---|
| Permission levels, and a stop button that ends the session. | App |
| A visible sign while the camera, microphone, screen or tunnel is in use. | App |
| Only granted `host:port` pairs on the current WiFi network. No loopback or tailnet addresses. | App |
| Banking, password manager, authenticator and SMS apps are excluded from screen and notifications. | App |
| Odin's Eye and Android's settings can be read, but never touched, so that Claude cannot approve its own requests. The installer, the system's own screens and Tailscale cannot even be read. | App |
| Changes made through the tunnel wait for approval. | Gateway |
| Passwords go from the phone to the gateway, never into the prompt or the logs. | Gateway |
| The agent reaches the phone, the network and the server only through its tools. | Server isolation |

**The app cannot judge what happens inside the tunnel or the meaning of a tap.** The tunnel carries encrypted
bytes, and a tap may press "Send". Anything not known to be read-only therefore needs approval.

Pages that the model writes run in the app without network access, so that a misled one cannot send out what it shows.

Photos, audio and personal data that Claude uses are sent to the model API. The microphone and camera also
capture other people, so they never start by themselves.

## Known limits

Android sets these, not the design:

- The camera and microphone cannot normally be started from the background. A session must begin with the
  app open and keep a visible notification.
- Other apps' private data is not readable without root. Claude sees their notifications and their screen.
- Some apps hide their screen or block accessibility services. A locked phone allows little screen control.
- Sideloaded apps need "restricted settings" allowed by hand before using accessibility.

Others:

- **It can cut its own access.** Changing WiFi, IP address or firmware may drop the tunnel. Keep the
  control connection on mobile data when possible, back up first and stay near the device.
- Guest and hotel WiFi often isolates devices from each other.
- The phone must be present. For a permanent remote site, use an always-on Tailscale subnet router there.

## Milestones

This is the build order, not a limit on scope.

| Milestone | Done when |
|---|---|
| M0 Spikes | The open questions marked M0 have a tested answer on the real phone. |
| M1 First sense | "What am I looking at?" works: chat, capability list, permissions and camera. |
| M2 Reach | Claude changes the router's DNS after approval, then uses `adb` on a TV through the same tunnel. |
| M3 More senses | Voice, location, notifications, calendar and files. |
| M4 Hands | Claude completes a task in another app, with approval before the final step. |
| M5 Radios | Bluetooth, NFC and USB. |

M1 proves the generic design: M3 to M5 should add capabilities without changing the protocol or the gateway.

## Decisions

| Decision | Reason |
|---|---|
| Capabilities published by the phone | Scope stays open without changing the server. |
| Own app instead of Termux | One place for voice, permissions and approvals. No dependence on `adb` for the phone. |
| Generic TCP tunnel | Existing server tools work with any device. |
| Providers sit behind one interface | Chats live in the gateway, so another model can continue them without changes to the app or the senses. |
| Claude runs on the server | The phone needs no model tooling, and the tools already run on Linux. |
| Kotlin app, Python gateway | Native Android APIs; Python is the maintainer's main language. |

## Open questions

1. **M0:** Can the app keep the control connection on mobile data while tunnel sockets use a WiFi network
   with no internet, with the Tailscale VPN active?
2. **M0:** Tailscale or Cloudflare Tunnel to reach the server? Start with Tailscale, which exposes nothing
   publicly, unless question 1 rules it out.
3. **M0:** Do the connection, camera and microphone survive with the screen off for a whole session?
4. **M1:** Claude Agent SDK or Claude Code in headless mode? Choose the one that accepts tools published at
   run time and lets the gateway block a call until the phone answers.
5. **M3:** Should events let Claude start a conversation by itself, or only be read when asked? Scheduled tasks already do,
   with only the web.
