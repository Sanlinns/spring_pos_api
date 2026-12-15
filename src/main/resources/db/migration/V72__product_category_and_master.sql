-- Catalog definitions have no stock or price ownership. Existing product snapshots remain untouched.
CREATE TABLE product_categories (
    id bigserial PRIMARY KEY,
    shop_id bigint NOT NULL REFERENCES shops(id),
    code varchar(64) NOT NULL CHECK(code=btrim(code) AND code=upper(code) AND code<>''),
    name varchar(120) NOT NULL CHECK(btrim(name)<>''),
    description varchar(1000), active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
    created_by_user_id bigint REFERENCES users(id),
    CONSTRAINT uq_category_shop_id UNIQUE(shop_id,id),
    CONSTRAINT uq_category_shop_code UNIQUE(shop_id,code)
);
CREATE UNIQUE INDEX uq_category_shop_name ON product_categories(shop_id,lower(btrim(name)));
CREATE INDEX idx_category_shop_active ON product_categories(shop_id,active,id);
CREATE INDEX idx_category_shop_search ON product_categories(shop_id,lower(name) text_pattern_ops);

CREATE TABLE product_masters (
    id bigserial PRIMARY KEY, shop_id bigint NOT NULL REFERENCES shops(id), category_id bigint NOT NULL,
    product_name varchar(255) NOT NULL CHECK(btrim(product_name)<>''),
    unit varchar(30) NOT NULL CHECK(btrim(unit)<>''),
    product_type varchar(32) NOT NULL DEFAULT 'OTHER' CHECK(product_type IN ('DRINK','FOOD','SNACK','OTHER')),
    image_path varchar(512), note text, active boolean NOT NULL DEFAULT true, version bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_master_shop_id UNIQUE(shop_id,id),
    CONSTRAINT fk_master_shop_category FOREIGN KEY(shop_id,category_id) REFERENCES product_categories(shop_id,id)
);
CREATE UNIQUE INDEX uq_master_definition ON product_masters(shop_id,category_id,lower(btrim(product_name)),lower(btrim(unit)));
CREATE INDEX idx_master_shop_category_active ON product_masters(shop_id,category_id,active,id);
CREATE INDEX idx_master_shop_active ON product_masters(shop_id,active,id);
CREATE INDEX idx_master_shop_search ON product_masters(shop_id,lower(product_name) text_pattern_ops);

ALTER TABLE products ADD COLUMN product_master_id bigint NULL;
ALTER TABLE products ADD CONSTRAINT fk_product_shop_master
    FOREIGN KEY(shop_id,product_master_id) REFERENCES product_masters(shop_id,id);
ALTER TABLE products ADD CONSTRAINT chk_product_master_shop CHECK(product_master_id IS NULL OR shop_id IS NOT NULL);
CREATE INDEX idx_products_shop_master ON products(shop_id,product_master_id);
