# Odin's Eye for iPhone

Native app, in SwiftUI, for iOS 17 or later. It talks to the same [gateway](../gateway) as the Android app: chats, photos
and files, approvals, steps, options, pages, and each person's own Claude session or models with an API key.

It does not lend the phone to the agent: there are no senses, tunnel, screen control or scheduled tasks. It gives no
notifications either. When it comes back to the front, it goes on with the answers that the server kept.

| Path | Contents |
|---|---|
| `Core` | Everything but the screens. It also builds on Linux: `cd Core && swift test` |
| `App` | The screens, the network and the Keychain |
| `UITests` | One whole visit, against the real gateway with a scripted model |
| `project.yml` | What [XcodeGen](https://github.com/yonaskolb/XcodeGen) makes the Xcode project from |

On a Mac:

```bash
xcodegen
python3 UITests/stand_in.py xcodebuild test -project OdinsEye.xcodeproj -scheme OdinsEye \
  -destination "platform=iOS Simulator,name=iPhone 16" CODE_SIGN_IDENTITY=-
```

Without one, push the branch: the [iOS workflow](../../.github/workflows/ios.yml) builds it, runs the tests and keeps
the screenshots for a week.

## Pairing

The app has no address inside. Each person types the one of their server, which needs a certificate that the iPhone trusts,
such as [the one of Tailscale](../../README.md#iphone), and the 8-digit code from `gateway.py pair`.
