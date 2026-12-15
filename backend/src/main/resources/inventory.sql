CREATE SCHEMA IF NOT EXISTS inventory;
CREATE TABLE IF NOT EXISTS stock(id text PRIMARY KEY, available int NOT NULL CHECK(available>=0));
INSERT INTO stock VALUES ('latte',16),('filter',18),('cold',12),('tea',14),('roll',10),('butter',8) ON CONFLICT DO NOTHING;
CREATE TABLE IF NOT EXISTS reservations(ticket uuid PRIMARY KEY,state text NOT NULL);
