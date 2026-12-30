#!/usr/bin/env bash
# Run on the home server: deploy.sh dev|pro. Installs the environment, or updates it to its branch.
# ODINSEYE_REPO is the repository to install from, for a fork.
set -euo pipefail

case "${1:-}" in
    dev) branch=develop port=8792 ;;
    pro) branch=main port=8791 ;;
    *) echo "usage: deploy.sh dev|pro" >&2; exit 2 ;;
esac
code="$HOME/odinseye/$1"
config="$HOME/.config/odinseye/$1"

if [ -d "$code/.git" ]; then
    git -C "$code" pull -q --ff-only
else
    git clone -q --branch "$branch" "${ODINSEYE_REPO:-https://github.com/Eri9523/odins-eye.git}" "$code"
fi

umask 077
mkdir -p "$config"
host=$(tailscale ip -4)
printf 'ODINSEYE_HOST=%s\nODINSEYE_PORT=%s\n' "$host" "$port" > "$config/service.conf"
[ -s "$config/cert.pem" ] || openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 3650 \
    -subj "/CN=odinseye-$1" -addext "subjectAltName=IP:$host" \
    -keyout "$config/key.pem" -out "$config/cert.pem" 2>/dev/null

mkdir -p "$HOME/.config/systemd/user"
install -m 644 "$code/packages/gateway/odinseye@.service" "$HOME/.config/systemd/user/odinseye@.service"
systemctl --user daemon-reload
systemctl --user enable -q "odinseye@$1"
systemctl --user restart "odinseye@$1"
sleep 2
systemctl --user is-active "odinseye@$1"
git -C "$code" log -1 --format='%h %s'
