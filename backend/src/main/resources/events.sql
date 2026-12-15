CREATE TABLE IF NOT EXISTS outbox(seq bigserial PRIMARY KEY, event_id uuid UNIQUE, order_id uuid NOT NULL, body text NOT NULL, published timestamptz);
CREATE INDEX IF NOT EXISTS pending ON outbox(seq) WHERE published IS NULL;
CREATE TABLE IF NOT EXISTS inbox(event_id uuid PRIMARY KEY, received timestamptz DEFAULT now());
