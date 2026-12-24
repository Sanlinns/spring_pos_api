-- Additive foundation. No previous Market tables exist in migrations V1-V80.
CREATE TABLE market_shops (
 id bigserial PRIMARY KEY,
 shop_id bigint NOT NULL UNIQUE REFERENCES shops(id),
 slug varchar(80) NOT NULL UNIQUE CHECK(slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
 display_name varchar(180) NOT NULL CHECK(btrim(display_name) <> ''),
 description varchar(2000), logo_url varchar(512), cover_image_url varchar(512),
 currency varchar(3) NOT NULL CHECK(currency IN ('MMK','THB','JPY')),
 status varchar(20) NOT NULL DEFAULT 'ACTIVE' CHECK(status IN ('ACTIVE','INACTIVE','SUSPENDED')),
 published boolean NOT NULL DEFAULT false,
 delivery_enabled boolean NOT NULL DEFAULT false, pickup_enabled boolean NOT NULL DEFAULT false,
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(id,shop_id)
);
CREATE INDEX idx_market_shops_public ON market_shops(status,published,id);
CREATE TABLE market_customers (
 id bigserial PRIMARY KEY, auth_subject varchar(255) NOT NULL UNIQUE,
 email varchar(254) NOT NULL, display_name varchar(180) NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE products ADD CONSTRAINT uq_market_product_tenant UNIQUE(id,shop_id);
CREATE TABLE market_publications (
 id bigserial PRIMARY KEY, market_shop_id bigint NOT NULL,
 shop_id bigint NOT NULL, product_id bigint NOT NULL,
 published boolean NOT NULL DEFAULT false,
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(market_shop_id,product_id),
 FOREIGN KEY(market_shop_id,shop_id) REFERENCES market_shops(id,shop_id),
 FOREIGN KEY(product_id,shop_id) REFERENCES products(id,shop_id)
);
CREATE INDEX idx_market_publications_visible ON market_publications(market_shop_id,published,product_id);
CREATE INDEX idx_market_publications_product ON market_publications(product_id,shop_id);
CREATE TABLE market_audit_events (
 id bigserial PRIMARY KEY, shop_id bigint NOT NULL REFERENCES shops(id),
 actor_user_id bigint NOT NULL REFERENCES users(id), action varchar(40) NOT NULL,
 product_id bigint, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_market_audit_shop ON market_audit_events(shop_id,created_at,id);
