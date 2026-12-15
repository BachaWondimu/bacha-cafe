CREATE SCHEMA IF NOT EXISTS auth;
CREATE TABLE IF NOT EXISTS users(id uuid PRIMARY KEY,email text UNIQUE NOT NULL,password_hash text NOT NULL,role text NOT NULL);
CREATE TABLE IF NOT EXISTS sessions(hash text PRIMARY KEY, uid uuid REFERENCES users(id),expires timestamptz NOT NULL);
