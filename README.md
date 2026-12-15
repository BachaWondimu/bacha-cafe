# Bacha Café

A pickup-order demo with six Spring Boot services, React and TypeScript, PostgreSQL and Kafka. Choose pay at pickup or [Stripe-hosted test checkout](docs/payments.md). The café never receives card numbers or CVCs. Notifications appear in the app.

## Run locally

Use Docker Compose v2, Bash and OpenSSL. Allow roughly 8 GB of RAM for Docker. Run from the repository root.

```bash
bash ops/init.sh
docker compose config -q
docker compose up -d --build
docker compose ps
curl -fsS http://localhost:8080/api/v1/products
```

Give Spring and Kafka time to start. If the menu is unavailable, inspect `docker compose logs --tail=60 orders catalog kafka web`. The web container may start before Spring is ready.

1. Open [Bacha Café](http://localhost:8080), register with a demo email and a password of at least 10 characters, and add items to your bag.
2. Select Pay at pickup and place your order. It stays unpaid until staff confirms collection. To test a card, configure Stripe first.
3. Open another browser window and sign in as staff@cafe.local using STAFF_PASSWORD from the generated .env file. Move the ticket through preparation to ready, confirm payment collection, then complete it. You can cancel an unpaid pickup order before preparation.
4. Stop with `docker compose down`. Data stays in named volumes. Only use `docker compose down -v` to destroy disposable demo data.

Secrets are generated locally. The staff and admin@cafe.local accounts are seeded on first boot. Changing the environment later does not rotate existing database passwords or user hashes.

## How checkout works

| Process | Owns |
|---|---|
| auth | BCrypt credentials, 15-minute signed access tokens and hashed rotating seven-day refresh tokens |
| catalog | Active menu and prices in integer cents |
| orders | Customer history, price snapshots, checkout deduplication and staff transitions |
| inventory | Row locks, stock reservations and compensating releases |
| payments | Stripe test sessions, webhook verification and counter payment records |
| notifications | Per-customer event history |

All six processes run the same Java 21 artifact with different Spring profiles. Each uses a separate PostgreSQL schema in one database. The demo shares database credentials and a JWT signing secret, so schemas are an organizational boundary only. Browser tokens live in memory. Refreshing the page requires signing in again. Logout revokes refresh access while issued access tokens expire normally.

The order transaction writes the ticket and a CREATED event together. A relay waits for Kafka acknowledgement before marking the outbox row published. Each consumer group records the event UUID in its inbox in the same transaction as the state change. Retrying delivery after a crash therefore does not deduct stock twice. Messages use the order ID as the partition key.

Inventory locks product rows in sorted order. Insufficient stock produces SOLD_OUT without a partial reservation. RESERVED creates an unpaid pickup or pending card payment. Expired card checkouts and cancelled pickups release stock. Only a verified Stripe test webhook or a staff collection action can record payment. State changes are eventually consistent. The browser polls every 3.5 seconds when signed in.

## Verify and observe

Run the following on a fresh disposable stack with Python 3. The smoke test creates accounts and orders and consumes one croissant.

```bash
set -a
source .env
set +a
python3 tests/smoke.py
# Optional in an environment with Playwright and Chromium installed
python3 tests/browser.py
```

[Prometheus targets](http://localhost:9090/targets) should show six services. Check `cafe_outbox_pending` for delayed publication and `sum by (service) (rate(http_server_requests_seconds_count[5m]))` for traffic. Inspect [Jaeger](http://localhost:16686) for HTTP and Kafka spans. A scheduled relay starts a separate trace, so use ticket IDs in the event history to follow the entire workflow. Logs use structured JSON. Management endpoints and the broker stay on the Compose network.

## Deployment and scope

[Optional Lightsail instructions](aws/README.md) launch a private, billable single-host demo. Local Compose requires no AWS account. No cloud resources are created on push.

Use [the runtime API](docs/pickup-api.md), backend/, frontend/src/main.tsx and compose.yaml for this branch. The original services/ starter modules, docker/ file, unused frontend placeholders and earlier design documents are retained as planning history. The implementation uses Spring Boot 3.5, Java 21 and PostgreSQL.

This demo has one broker, no automatic failover and no retention job for inbox, outbox or session records. Repeated handler failures can stall a partition. Add dead-letter handling, database migrations, per-service credentials, refunds and payment reconciliation and production monitoring before accepting real orders.
