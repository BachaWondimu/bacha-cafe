#!/usr/bin/env bash
# Use with isolated test data, running Kafka and PostgreSQL, and no other café processes.
set -euo pipefail
: "${DB_PASSWORD:?Provide your disposable PostgreSQL password}"
tmp=$(mktemp -d)
trap 'kill $(jobs -p) 2>/dev/null || true; wait; rm -rf "$tmp"' EXIT
cp -r backend/src backend/pom.xml "$tmp/"
sed 's|https://api.stripe.com|http://127.0.0.1:9191|' backend/src/main/java/cafe/Checkout.java > "$tmp/src/main/java/cafe/Checkout.java"
(cd "$tmp" && mvn -q package)
export STRIPE_SECRET_KEY=sk_test_fixture STRIPE_WEBHOOK_SECRET=whsec_fixture CARD_ENABLED=true
export STAFF_PASSWORD=local-testing-only JWT_SECRET=$(openssl rand -hex 32)
port=8080
for role in auth catalog orders inventory payments notifications; do
  port=$((port+1))
  PORT=$port SERVICE=$role java -Xmx200m -jar "$tmp/target/cafe-1.0.0.jar" > "$tmp/$role.log" 2>&1 &
done
for port in {8081..8086}; do
  curl -fsS --retry 45 --retry-connrefused --retry-delay 2 "http://localhost:$port/actuator/health"
done
DIRECT=1 python3 tests/stripe_stub.py
