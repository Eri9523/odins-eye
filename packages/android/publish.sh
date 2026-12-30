#!/usr/bin/env bash
# Run on the home server: publish.sh dev|pro ["what is new"]. Builds the app and offers it to the phone, which installs it only if the user approves it there.
set -euo pipefail
case "${1:-}" in
    dev) task=assembleDevDebug apk=dev/debug/app-dev-debug.apk ;;
    pro) task=assembleProRelease apk=pro/release/app-pro-release.apk ;;
    *) echo "Usage: publish.sh dev|pro [\"what is new\"]" >&2; exit 2 ;;
esac
cd "$(dirname "$0")"
[ -s "gateway-$1.properties" ] || { echo "gateway-$1.properties is missing" >&2; exit 1; }
# The version is the number of commits, so the app must be exactly the last one.
[ -z "$(git status --porcelain)" ] || { echo "Commit the changes first" >&2; exit 1; }
version=$(git rev-list --count HEAD)
./gradlew -q ":app:$task"

folder="$HOME/.config/odinseye/$1/app"
umask 077
mkdir -p "$folder"
cp "app/build/outputs/apk/$apk" "$folder/$version.apk.new"
printf '%s\n' "${2:-}" > "$folder/$version.txt"
mv "$folder/$version.apk.new" "$folder/$version.apk"
find "$folder" \( -name '*.apk' -o -name '*.txt' \) ! -name "$version.*" -delete
echo "$1: version $version published"
