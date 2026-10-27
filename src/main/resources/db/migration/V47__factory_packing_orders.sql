CREATE TABLE factory_customers (
 id uuid PRIMARY KEY, shop_id bigint NOT NULL REFERENCES shops(id),
 type varchar(20) NOT NULL CHECK(type IN ('SHOP','CUSTOMER')),
 code varchar(100) NOT NULL CHECK(code=upper(trim(code)) AND code ~ '^[A-Z0-9][A-Z0-9._:-]{0,99}$' AND code NOT LIKE 'FC-%'),
 name varchar(200) NOT NULL CHECK(length(trim(name))>0), phone varchar(50), address varchar(2000),
 active boolean NOT NULL DEFAULT true, version bigint NOT NULL DEFAULT 0 CHECK(version>=0),
 UNIQUE(shop_id,id), UNIQUE(shop_id,code)
);
CREATE SEQUENCE factory_order_number;
CREATE TABLE factory_orders (
 id uuid PRIMARY KEY, shop_id bigint NOT NULL REFERENCES shops(id), buyer_id uuid NOT NULL,
 order_number varchar(40) NOT NULL UNIQUE DEFAULT ('FO-'||lpad(nextval('factory_order_number')::text,12,'0')),
 client_draft_id uuid, import_payload jsonb NOT NULL,
 status varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','CONFIRMED','CANCELLED')),
 version bigint NOT NULL DEFAULT 0 CHECK(version>=0), document jsonb NOT NULL,
 created_by bigint NOT NULL REFERENCES users(id), created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(shop_id,id), UNIQUE(shop_id,client_draft_id),
 FOREIGN KEY(shop_id,buyer_id) REFERENCES factory_customers(shop_id,id)
);
CREATE INDEX factory_order_history ON factory_orders(shop_id,created_at DESC,id);
CREATE TABLE factory_order_idempotency (
 shop_id bigint NOT NULL REFERENCES shops(id), operation varchar(100) NOT NULL, key varchar(128) NOT NULL,
 payload jsonb NOT NULL, response jsonb NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(shop_id,operation,key)
);
ALTER TABLE factory_finished_balances ADD COLUMN reserved_quantity numeric(30,0) NOT NULL DEFAULT 0
 CHECK(reserved_quantity>=0 AND reserved_quantity<=quantity);
CREATE TABLE factory_order_reservations (
 shop_id bigint NOT NULL, order_id uuid NOT NULL, item_id bigint NOT NULL, source_version bigint NOT NULL,
 warehouse_id bigint NOT NULL, location_id bigint NOT NULL, batch varchar(100) NOT NULL,
 quantity numeric NOT NULL CHECK(quantity>0 AND quantity<1e24 AND scale(quantity)=0),
 released_at timestamptz,
 PRIMARY KEY(shop_id,order_id,item_id,source_version,warehouse_id,location_id,batch),
 FOREIGN KEY(shop_id,order_id) REFERENCES factory_orders(shop_id,id),
 FOREIGN KEY(shop_id,item_id,source_version,warehouse_id,location_id,batch)
 REFERENCES factory_finished_balances(shop_id,item_id,source_version,warehouse_id,location_id,batch)
);
-- Balance is the single concurrency boundary for both POS and reservations.
-- Its existing event trigger also publishes reservation-only changes.
CREATE FUNCTION factory_reservation_balance() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'Reservation history is immutable'; END IF;
 IF TG_OP='UPDATE' THEN
  IF OLD.released_at IS NOT NULL OR NEW.released_at IS NULL OR
   (to_jsonb(NEW)-'released_at') IS DISTINCT FROM (to_jsonb(OLD)-'released_at')
  THEN RAISE EXCEPTION 'Only reservation release is allowed'; END IF;
 END IF;
 UPDATE factory_finished_balances SET reserved_quantity=reserved_quantity+
  CASE WHEN TG_OP='INSERT' THEN NEW.quantity ELSE -NEW.quantity END
 WHERE shop_id=NEW.shop_id AND item_id=NEW.item_id AND source_version=NEW.source_version
 AND warehouse_id=NEW.warehouse_id AND location_id=NEW.location_id AND batch=NEW.batch;
 RETURN NEW;
END $$;
CREATE TRIGGER factory_reservation_balance BEFORE INSERT OR UPDATE OR DELETE ON factory_order_reservations
 FOR EACH ROW EXECUTE FUNCTION factory_reservation_balance();
CREATE FUNCTION factory_order_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='DELETE' OR OLD.status='CANCELLED' THEN RAISE EXCEPTION 'Order history is immutable'; END IF;
 IF (NEW.id,NEW.shop_id,NEW.order_number,NEW.client_draft_id,NEW.import_payload,NEW.created_by,NEW.created_at)
 IS DISTINCT FROM (OLD.id,OLD.shop_id,OLD.order_number,OLD.client_draft_id,OLD.import_payload,OLD.created_by,OLD.created_at)
 THEN RAISE EXCEPTION 'Order identity is immutable'; END IF;
 IF OLD.status='CONFIRMED' AND (NEW.status<>'CANCELLED' OR NEW.document IS DISTINCT FROM OLD.document OR NEW.buyer_id<>OLD.buyer_id)
 THEN RAISE EXCEPTION 'Confirmed order snapshots are immutable'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER factory_order_guard BEFORE UPDATE OR DELETE ON factory_orders FOR EACH ROW EXECUTE FUNCTION factory_order_guard();
CREATE VIEW factory_packing_stock AS
 SELECT b.*,r.id AS representative_production_id,r.snapshot,r.barcode,
 (SELECT jsonb_agg(jsonb_build_object('id',p.production_id,'number',fp.production_number) ORDER BY p.production_id)
  FROM factory_finished_sources p JOIN factory_productions fp ON fp.shop_id=p.shop_id AND fp.id=p.production_id
  WHERE p.shop_id=b.shop_id AND p.item_id=b.item_id AND p.source_version=b.source_version
  AND p.warehouse_id=b.warehouse_id AND p.location_id=b.location_id AND p.normalized_batch=b.batch AND p.status='CONFIRMED') AS productions,
 s.version AS pricing_version,
 CASE WHEN s.status='FINALIZED' AND i.snapshot->>'ready'='true' AND s.currency_code=b.currency
 THEN (i.snapshot->'values'->>'price')::numeric END AS current_price,
 (w.active AND l.active) AS location_active
 FROM factory_finished_balances b
 JOIN LATERAL (SELECT p.* FROM factory_finished_sources p WHERE p.shop_id=b.shop_id AND p.item_id=b.item_id
 AND p.source_version=b.source_version AND p.warehouse_id=b.warehouse_id AND p.location_id=b.location_id
 AND p.normalized_batch=b.batch AND p.production_id IS NOT NULL AND p.status='CONFIRMED' ORDER BY p.id LIMIT 1) r ON true
 JOIN factory_warehouses w ON w.shop_id=b.shop_id AND w.id=b.warehouse_id
 JOIN factory_locations l ON l.shop_id=b.shop_id AND l.warehouse_id=b.warehouse_id AND l.id=b.location_id
 LEFT JOIN factory_costing_sheets s ON s.shop_id=b.shop_id AND s.id=b.sheet_id
 LEFT JOIN factory_costing_items i ON i.costing_sheet_id=s.id AND i.id=b.item_id;
