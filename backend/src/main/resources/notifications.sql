CREATE SCHEMA IF NOT EXISTS notifications;
CREATE TABLE IF NOT EXISTS messages(id uuid PRIMARY KEY,owner uuid NOT NULL,ticket uuid NOT NULL, status text NOT NULL,created timestamptz DEFAULT now());
