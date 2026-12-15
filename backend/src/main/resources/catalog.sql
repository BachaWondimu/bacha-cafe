CREATE SCHEMA IF NOT EXISTS catalog;
CREATE TABLE IF NOT EXISTS products(id text PRIMARY KEY,name text NOT NULL,category text NOT NULL, cents int NOT NULL CHECK(cents BETWEEN 1 AND 100000), active boolean DEFAULT true);
INSERT INTO products VALUES ('latte','Honey latte','Coffee',525,true),('filter','Ethiopian pour-over','Coffee',425,true),('cold','Cold brew','Coffee',450,true),('tea','Ginger chai','Tea',475,true),('roll','Cardamom bun','Bakery',395,true),('butter','Butter croissant','Bakery',350,true) ON CONFLICT DO NOTHING;
