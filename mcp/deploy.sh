#!/usr/bin/env bash
set -euo pipefail
umask 077
root="$HOME/.local/share/miru-schedule"
units="$HOME/.config/systemd/user"
service=miru-schedule.service
cd -- "$(dirname -- "$0")"
sha256sum --quiet --check SHA256SUMS
node --test
install -d -m 700 "$root" "$root/releases" "$root/data" "$units"
exec 9>"$root/deploy.lock"
flock -n 9
revision=$(sha256sum SHA256SUMS | cut -c1-24)
release="$root/releases/$revision"
if [[ ! -d "$release" ]]; then
    staging=$(mktemp -d "$root/releases/pending.XXXXXXXX")
    cp -a -- . "$staging/"
    mv -T -- "$staging" "$release"
fi
(cd -- "$release" && sha256sum --quiet --check SHA256SUMS)
if [[ ! -f "$root/credentials.env" ]]; then
    MIRU_HOME="$root" python3 - <<'PY'
import os, secrets
from pathlib import Path
file = Path(os.environ['MIRU_HOME']) / 'credentials.env'
with file.open('x') as stream:
    stream.write(f'MIRU_PHONE_TOKEN={secrets.token_hex(32)}\nMIRU_MCP_TOKEN={secrets.token_hex(32)}\n')
PY
fi
previous=$(readlink "$root/current" || true)
if [[ -n "$previous" && "$previous" != "$root/releases/"* ]]; then
    printf '%s\n' 'Unexpected current release owner' >&2
    exit 1
fi
if [[ -e "$units/$service" ]]; then
    cmp -- miru-schedule.service "$units/$service"
else
    install -m 644 miru-schedule.service "$units/$service"
fi
switch() {
    local temporary
    temporary=$(mktemp -d "$root/activation.XXXXXXXX")
    ln -s -- "$1" "$temporary/current"
    mv -Tf -- "$temporary/current" "$root/current"
    rmdir -- "$temporary"
}
healthy() {
    for _ in {1..20}; do
        if systemctl --user is-active --quiet "$service" &&
            curl --fail --silent --show-error --max-time 2 http://127.0.0.1:18794/healthz | grep -q '"ready":true'; then
            return 0
        fi
        sleep 1
    done
    return 1
}
switch "$release"
if ! { systemctl --user daemon-reload && systemctl --user restart "$service" &&
    healthy && systemctl --user enable "$service"; }; then
    if [[ -n "$previous" ]]; then
        switch "$previous"
        systemctl --user restart "$service"
        healthy
    else
        systemctl --user disable --now "$service" || true
        unlink -- "$root/current"
    fi
    exit 1
fi
printf 'Miru release %s active\n' "$revision"
