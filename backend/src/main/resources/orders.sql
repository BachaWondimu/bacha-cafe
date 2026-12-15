CREATE SCHEMA IF NOT EXISTS orders;
CREATE TABLE IF NOT EXISTS tickets(id uuid PRIMARY KEY, owner uuid NOT NULL, reference uuid NOT NULL, fingerprint text NOT NULL, status text NOT NULL, total int NOT NULL, note text NOT NULL, created timestamptz DEFAULT now(), UNIQUE(owner,reference));
CREATE TABLE IF NOT EXISTS items(ticket uuid REFERENCES tickets(id), product text, name text, qty int CHECK(qty>0), cents int, PRIMARY KEY(ticket,product));
ALTER TABLE tickets ADD COLUMN IF NOT EXISTS method text NOT NULL DEFAULT 'LEGACY';
ALTER TABLE tickets ADD COLUMN IF NOT EXISTS payment_state text NOT NULL DEFAULT 'SIMULATED';
