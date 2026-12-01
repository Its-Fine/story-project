#!/usr/bin/env bash
set -Eeuo pipefail

install -m 0600 /run/secrets/agent_host_key /etc/ssh/ssh_host_ed25519_key
install -m 0644 /run/secrets/agent_host_key.pub /etc/ssh/ssh_host_ed25519_key.pub

socket_path=/var/run/docker.sock
if [[ ! -S "$socket_path" ]]; then
  echo "Docker socket is not available at $socket_path" >&2
  exit 1
fi

socket_gid="$(stat -c '%g' "$socket_path")"
socket_group="$(getent group "$socket_gid" | cut -d: -f1 || true)"
if [[ -z "$socket_group" ]]; then
  socket_group=host-docker
  groupadd --gid "$socket_gid" "$socket_group"
fi

usermod --append --groups "$socket_group" jenkins
exec /usr/local/bin/setup-sshd
