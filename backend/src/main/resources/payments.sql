CREATE SCHEMA IF NOT EXISTS payments;
CREATE TABLE IF NOT EXISTS payments(ticket uuid PRIMARY KEY, owner uuid NOT NULL, total int NOT NULL, state text NOT NULL);
ALTER TABLE payments ADD COLUMN IF NOT EXISTS session_id text UNIQUE;
ALTER TABLE payments ADD COLUMN IF NOT EXISTS checkout_url text;
ALTER TABLE payments ADD COLUMN IF NOT EXISTS reservation text;
ALTER TABLE payments ADD COLUMN IF NOT EXISTS created timestamptz NOT NULL DEFAULT now();
