CREATE SCHEMA IF NOT EXISTS payments;
CREATE TABLE IF NOT EXISTS payments(ticket uuid PRIMARY KEY, owner uuid NOT NULL, total int NOT NULL, state text NOT NULL);
