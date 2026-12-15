#!/usr/bin/env bash
set -euo pipefail
umask 077
set -C
if [[ -e .env ]]; then echo "Preserving existing .env"; exit 0; fi
for key in DB_PASSWORD JWT_SECRET STAFF_PASSWORD ADMIN_PASSWORD; do
  value=$(openssl rand -hex 32)
  printf '%s=%s\n' "$key" "$value"
done > .env
