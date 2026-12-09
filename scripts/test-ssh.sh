#!/usr/bin/env bash
# Disposable, loopback-only OpenSSH/tmux integration fixture; no real host or keys.
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
sshd=$(command -v sshd)
fixture=$(mktemp -d)
server_pid=
cleanup() {
    TMUX_TMPDIR="$fixture" TMUX= tmux kill-server >/dev/null 2>&1 || true
    if [[ -n $server_pid ]]; then kill "$server_pid" 2>/dev/null || true; fi
    rm -rf -- "$fixture"
}
trap cleanup EXIT

export TMUX_TEST_SOCKET_DIR="$fixture"
export TMUX_TEST_SSH_USER=$(id -un)
export TMUX_TEST_SSH_PORT=$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')
export TMUX_TEST_SSH_AUTHORIZED_KEYS="$fixture/authorized_keys"
export TMUX_TEST_SSH_HOST_KEY="$fixture/host_key.pub"
ssh-keygen -q -t ecdsa -b 256 -N '' -f "$fixture/host_key"
install -m 600 /dev/null "$TMUX_TEST_SSH_AUTHORIZED_KEYS"

cat > "$fixture/sshd_config" <<EOF
ListenAddress 127.0.0.1
Port $TMUX_TEST_SSH_PORT
PidFile $fixture/sshd.pid
HostKey $fixture/host_key
AuthorizedKeysFile $TMUX_TEST_SSH_AUTHORIZED_KEYS
AllowUsers $TMUX_TEST_SSH_USER
PermitRootLogin prohibit-password
PasswordAuthentication no
KbdInteractiveAuthentication no
UsePAM yes
DisableForwarding yes
Subsystem sftp internal-sftp
StrictModes no
SetEnv TMUX_TMPDIR=$fixture
EOF

"$sshd" -t -f "$fixture/sshd_config"
"$sshd" -D -e -f "$fixture/sshd_config" > "$fixture/sshd.log" 2>&1 &
server_pid=$!
for ((tries=0; tries<20; tries++)); do
    if grep -q 'Server listening on 127.0.0.1' "$fixture/sshd.log"; then break; fi
    sleep 0.15
done
if ! grep -q 'Server listening on 127.0.0.1' "$fixture/sshd.log"; then
    tail -15 "$fixture/sshd.log" >&2
    exit 1
fi
if ! ./gradlew --console=plain :app:testDebugUnitTest --tests '*SshTmuxIntegrationTest' --rerun; then
    tail -25 "$fixture/sshd.log" >&2
    exit 1
fi
