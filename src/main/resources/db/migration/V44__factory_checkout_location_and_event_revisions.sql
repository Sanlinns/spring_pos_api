-- Do not change immutable receiving/sale movements or any existing balances.
ALTER TABLE factory_pos_mappings ADD COLUMN inventory_scope varchar(20) NOT NULL DEFAULT 'WAREHOUSE'
 CHECK(inventory_scope='WAREHOUSE');
ALTER TABLE factory_pos_mappings ADD CONSTRAINT factory_pos_mapping_sale_identity UNIQUE(shop_id,product_id,receiving_id);
ALTER TABLE factory_sale_movements ADD CONSTRAINT factory_sale_mapping_identity
 FOREIGN KEY(shop_id,product_id,receiving_id) REFERENCES factory_pos_mappings(shop_id,product_id,receiving_id) NOT VALID;
ALTER TABLE factory_pos_mappings ADD CONSTRAINT factory_mapping_conversion_range
 CHECK(stock_units_per_sale<1e30 AND length(pos_unit)<=200) NOT VALID;

CREATE FUNCTION factory_pos_mapping_validate() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE product_shop bigint;
BEGIN
 SELECT shop_id INTO product_shop FROM products WHERE id=NEW.product_id FOR KEY SHARE;
 IF product_shop IS DISTINCT FROM NEW.shop_id THEN RAISE EXCEPTION 'Factory mapping product belongs to another shop'; END IF;
 IF NOT EXISTS (SELECT 1 FROM factory_receivings r JOIN factory_locations l ON l.shop_id=r.shop_id AND l.warehouse_id=r.warehouse_id AND l.id=r.location_id
  JOIN factory_warehouses w ON w.shop_id=l.shop_id AND w.id=l.warehouse_id
  WHERE r.shop_id=NEW.shop_id AND r.id=NEW.receiving_id AND r.status='CONFIRMED' AND l.active AND w.active)
 THEN RAISE EXCEPTION 'Factory mapping requires confirmed warehouse stock at an active location'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER factory_pos_mapping_validate BEFORE INSERT ON factory_pos_mappings
 FOR EACH ROW EXECUTE FUNCTION factory_pos_mapping_validate();

-- Sequence IDs can be allocated before another transaction commits. A per-shop row version
-- serializes increments/commit visibility, so polling cannot skip a late committed event.
CREATE TABLE factory_stock_revisions (
 shop_id bigint PRIMARY KEY REFERENCES shops(id), version bigint NOT NULL CHECK(version>=0)
);
INSERT INTO factory_stock_revisions(shop_id,version) SELECT shop_id,max(id) FROM factory_stock_events GROUP BY shop_id;
CREATE OR REPLACE FUNCTION factory_balance_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO factory_stock_revisions(shop_id,version) VALUES(NEW.shop_id,1)
 ON CONFLICT(shop_id) DO UPDATE SET version=factory_stock_revisions.version+1;
 INSERT INTO factory_stock_events(shop_id) VALUES(NEW.shop_id);
 RETURN NEW;
END $$;
