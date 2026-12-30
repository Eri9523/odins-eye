#!/usr/bin/env bash
# Installs a built app on the connected phone and checks that Android still runs its services: install.sh dev|pro
set -euo pipefail
case "${1:-}" in
    dev) app=dev.odinseye.app.dev apk=dev/debug/app-dev-debug.apk ;;
    pro) app=dev.odinseye.app apk=pro/release/app-pro-release.apk ;;
    *) echo "Usage: install.sh dev|pro" >&2; exit 2 ;;
esac
cd "$(dirname "$0")"
adb=${ADB:-adb}

"$adb" install -r "app/build/outputs/apk/$apk"

# Android takes a few seconds to start them again after an update.
for _ in {1..15}; do
    sleep 1
    services=$("$adb" shell dumpsys activity services "$app" | tr -d '\r')
    missing=
    for service in ScreenService NotificationService; do
        # Listed only while it is alive: a service that crashed stays on in Settings, but is not here.
        grep -qE "ServiceRecord\{.* $app/(dev\.odinseye\.app)?\.$service " <<<"$services" || missing+=" $service"
    done
    [ -z "$missing" ] && { echo "$1: installed, screen control and notifications are on"; exit; }
done
echo "$1: installed, but NOT running:$missing. On the phone, turn Odin's Eye off and on again in Settings" >&2
exit 1
