# Test checkout on your Mac

Pay at pickup works without credentials. Card checkout opens a Stripe-hosted page in a new tab. Use a Stripe sandbox and test cards only. Wallet availability depends on Stripe settings and the browser and device.

## Connect local Stripe test mode

1. Start in the repository root. Run `bash ops/init.sh` if you have no .env yet. Keep your existing file and database volumes.
2. Install the [Stripe CLI](https://docs.stripe.com/stripe-cli/install) and run these commands in a terminal. Leave the listener running.

```bash
stripe login
stripe listen --events checkout.session.completed,checkout.session.expired --forward-to http://localhost:8080/api/v1/payments/webhook
```

3. In a separate terminal open the root .env file with `nano .env`. Append the following entries, replacing the placeholders with your [sandbox secret key](https://dashboard.stripe.com/test/apikeys) and the signing secret printed by the listener for that sandbox. Never share these values or commit them. The payment service rejects live keys.

```dotenv
STRIPE_SECRET_KEY=sk_test_REPLACE_ME
STRIPE_WEBHOOK_SECRET=whsec_REPLACE_ME
CAFE_URL=http://localhost:8080
```

4. Run `docker compose up -d --build`. Open [the café](http://localhost:8080), sign in, add an item and choose Credit or debit card. Continue to card checkout, then choose Enter card details on the ticket. Leave the café tab open.
5. On Stripe use 4242 4242 4242 4242, a future expiry, any three-digit CVC and fictitious billing details. Try 4000 0000 0000 0002 for a decline. Retry in the same session. See [Stripe test cards](https://docs.stripe.com/testing).
6. Return to the original tab. Confirm that the CLI shows HTTP 200 for the completion event. A redirect alone never changes payment state. If the signing secret changes, update .env and recreate the payments container with `docker compose up -d --force-recreate payments`.

## Behavior

The order reference deduplicates checkout submissions. A second checkout request for the same ticket reuses its Stripe session. The server supplies the price and checks the raw body signature, timestamp, test mode, session ID, ticket, currency, amount and payment status. A locked payment row makes duplicate completion events harmless. A transaction changes payment state and writes the Kafka outbox event together.

An unopened checkout releases its stock after about 30 minutes. An opened session is configured to expire one hour after reservation. The signed expiration event releases stock. Closing a tab does not immediately cancel a reservation. Keep the listener active. Missing events can leave a payment pending until delivery is retried. Paid card orders do not support cancellation or refunds yet.

Earlier simulated orders remain in history. New pickup orders show the outstanding amount throughout preparation. Only staff can confirm receipt when the order is ready. This is a manual record, not a card charge.

## Local regression fixture

With disposable PostgreSQL and Kafka on localhost, no café services running, DB_PASSWORD exported, Java 21, Maven and Python 3, run `bash tests/stripe.sh`. Set DB_URL and DB_USER if needed. It builds a temporary copy pointed to a loopback Stripe fixture. It checks server prices, ownership, stale or invalid payment transitions, bad signatures, wrong totals, duplicate deliveries and expiration. This fixture never contacts Stripe.
