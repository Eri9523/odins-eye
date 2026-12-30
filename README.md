# Odin's Eye

**Give an AI agent safe hands on any network you walk into.**

Your Android phone becomes the agent's door to what is around you. The agent runs on your home server and uses the
phone to see, hear and act, and to reach the routers, TVs and printers on the Wi-Fi where you are. You decide on the
phone what it can touch.

For example, at a friend's house: "change the DNS of this router". Claude asks for a photo to identify it, asks to
connect to `192.168.1.1:443`, and works on it from your server through the phone.

| You approve what it touches | It shows what it is doing | You set each sense |
|---|---|---|
| ![A request to connect to the router at 192.168.1.1, with the buttons No and Allow](docs/images/approval.png) | ![A chat where the agent checks a router, with its list of steps](docs/images/chat.png) | ![The settings, where each sense is on Allow, Ask every time or Off](docs/images/senses.png) |

*The real app, with sample data.*

The [guide](docs/guide.md) shows everything that you can do with it.

There is also a native [iPhone app](#iphone) to chat with the agent and approve what it does. It does not lend the phone's
senses or network.

## How it works

```mermaid
flowchart LR
    you([You]) <-->|chat and approvals| phone[Android phone]
    phone <-->|HTTPS over Tailscale| gateway[Gateway on your server]
    gateway <--> agent[Agent]
    phone -->|approved host and port| devices[Router, TV, printer...]
    phone --> senses[Camera, screen, apps, sensors...]
```

- **A door, not only a device.** A tunnel through the phone lets the server's own tools, such as `curl` or SSH, work on
  devices near you. It accepts only private addresses on the phone's Wi-Fi network.
- **You hold the keys.** Each sense is Off, Ask or Allow, and only the phone can change it. By default, each device
  address and port needs your approval once per chat. Auto mode asks less.
- **The phone publishes what it can do.** Adding a sense changes the app, not the server.
- **Not tied to one model.** Providers sit behind one interface and chats stay on your server. Claude is the
  default, and the app can add any server with the Anthropic API.

## Before you use it

This is a prototype, for one phone per environment.

- **The agent is not isolated on the server.** It runs as your user, so your approvals are the limit. Prefer a machine or
  user account without anything that you cannot afford to lose.
- Web pages, notifications and devices can contain instructions aimed at the model. The [design](docs/design.md#security)
  explains the risks and which limits are built.
- What the agent reads through the phone is sent to the model's provider.
- Only use it on networks and devices that you own or may manage.

## Get started

You need:

- A Linux server with systemd, Python 3.11 or later, Git, OpenSSL, [Tailscale](https://tailscale.com/download) and
  [Claude Code](https://code.claude.com/docs) signed in (`claude auth login`).
- A phone with Android 16 or later, with Tailscale on the same tailnet.
- For an iPhone instead, see [below](#iphone).
- To build the Android app: JDK 17, the Android SDK and `adb`. It can be the server or another computer.

The steps install the `pro` environment, which is the one for daily use.

**1. Install the gateway.** On the server:

```sh
loginctl enable-linger
git clone https://github.com/Eri9523/odins-eye.git
cd odins-eye
packages/gateway/deploy.sh pro
```

It prints `active` when it runs. It listens only on the server's Tailscale address, on port 8791. To install from your fork, set
`ODINSEYE_REPO` to its URL.

**2. Point the app to your gateway.** In the clone where you build the app, with the server's Tailscale address
(`tailscale ip -4`) in place of `100.x.y.z`:

```sh
cd packages/android
mkdir -p app/src/pro/res/raw
scp SERVER:.config/odinseye/pro/cert.pem app/src/pro/res/raw/gateway.crt   # cp, if you build on the server
printf 'url=https://100.x.y.z:8791\nname=YOUR_NAME\n' > gateway-pro.properties
```

The app trusts only that certificate. Git ignores both files.

**3. Build and install the app**, with the phone connected by USB and USB debugging on:

```sh
export ANDROID_HOME=~/Android/Sdk   # where your SDK is
./gradlew :app:assembleProRelease
adb install app/build/outputs/apk/pro/release/app-pro-release.apk
```

**4. Pair the phone.** On the server, get a code and type it in the app within 10 minutes:

```sh
ODINSEYE_CONFIG=~/.config/odinseye/pro python3 ~/odinseye/pro/packages/gateway/gateway.py pair
```

Then choose in the app which senses the agent can use. Screen control and notifications also need to be turned on in
Android's settings.

To update the gateway, run `deploy.sh pro` again. The [app](packages/android/README.md) and
[gateway](packages/gateway/README.md) pages cover app updates, scheduled tasks, email, other models and logs.

## iPhone

| You approve what it does | It answers with options | Your own accounts and models |
|---|---|---|
| ![A command that the agent wants to run on the server, with the buttons No and Allow](docs/images/ios-approval.png) | ![An answer with a table and two options to choose](docs/images/ios-answer.png) | ![The screen to sign in to Claude or add a model with an API key](docs/images/ios-accounts.png) |

It chats, sends photos and files, asks for your approval, shows pages and goes on with the answers that it left halfway.
It has no senses, tunnel, scheduled tasks or notifications.

**Its tests pass on a simulated iPhone, but nobody has used it on a real one yet.** There is no build to download: you need a
Mac with Xcode, and Apple asks for a paid developer account to share it with others through TestFlight. An environment
accepts one phone, so the iPhone takes the place of an Android phone paired with it.

An iPhone only trusts a certificate from a known authority. Once the gateway is installed, turn on HTTPS certificates in Tailscale's
admin console and, on the server, replace the gateway's certificate with one for its Tailscale name:

```sh
sudo tailscale set --operator=$USER   # once
cd ~/.config/odinseye/pro
tailscale cert --min-validity 720h --cert-file cert.pem --key-file key.pem SERVER.TAILNET.ts.net
systemctl --user restart odinseye@pro
```

It lasts 90 days, so repeat the last two commands every month. An Android app built with the earlier certificate stops
trusting the gateway. In the iPhone app, type `https://SERVER.TAILNET.ts.net:8791` and the pairing code.

The [iPhone page](packages/ios/README.md) says how to build and test it.

## Structure

| Path | Contents |
|---|---|
| [`packages/android`](packages/android) | Android app, in Kotlin |
| [`packages/ios`](packages/ios) | iPhone app, in Swift |
| [`packages/gateway`](packages/gateway) | Home server service, in Python, with only the standard library |
| [`docs/design.md`](docs/design.md) | Initial design |

## Develop

A second environment, `dev`, can run next to `pro` on the same server and phone. Nothing is shared between them.

| | dev | pro |
|---|---|---|
| Branch | `develop` | `main` |
| App | Odin's Eye DEV | Odin's Eye |
| Service | `odinseye@dev`, port 8792 | `odinseye@pro`, port 8791 |

`dev` needs a fork with a `develop` branch. The app does not build without a certificate in `res/raw`, not even for its tests.

```sh
cd packages/gateway && python3 -m unittest
cd packages/android && ./gradlew :app:testDevDebugUnitTest
cd packages/ios/Core && swift test   # also on Linux
```

## License

[MIT](LICENSE)
