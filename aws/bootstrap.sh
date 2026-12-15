#!/usr/bin/env bash
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y docker.io docker-compose-v2 git openssl curl
systemctl enable --now docker
git clone https://github.com/BachaWondimu/bacha-cafe.git /opt/bacha-cafe
cd /opt/bacha-cafe
git checkout --detach REVISION
bash ops/init.sh
export COMPOSE_PARALLEL_LIMIT=1
docker compose up -d --build
curl -fsS --retry 45 --retry-all-errors --retry-delay 5 http://localhost:8080/api/v1/products
touch /opt/cafe-ready
