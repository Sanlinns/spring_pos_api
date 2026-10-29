-- No GUC/session bypass: capabilities are private, transaction/backend scoped and
-- contain only IDs validated by the single deletion operation below.
CREATE TABLE factory_packing_delete_scope (
 backend integer NOT NULL, transaction_id bigint NOT NULL, shop_id bigint NOT NULL,
 production_id bigint NOT NULL, PRIMARY KEY(backend,transaction_id,shop_id,production_id)
);
REVOKE ALL ON factory_packing_delete_scope FROM PUBLIC;
CREATE TABLE factory_packing_product_deletions (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 shop_id bigint NOT NULL, item_id bigint NOT NULL, source_version bigint NOT NULL,
 sheet_id bigint NOT NULL, warehouse_id bigint NOT NULL, location_id bigint NOT NULL, batch text NOT NULL,
 product_name text, barcode text, previous_finished_stock numeric NOT NULL,
 productions jsonb NOT NULL, inventory_reversal jsonb NOT NULL,
 deleted_by bigint NOT NULL, deleted_at timestamptz NOT NULL DEFAULT clock_timestamp(), reason varchar(1000)
);
REVOKE ALL ON factory_packing_product_deletions FROM PUBLIC;
CREATE TRIGGER factory_packing_delete_audit_immutable BEFORE UPDATE OR DELETE ON factory_packing_product_deletions
 FOR EACH ROW EXECUTE FUNCTION factory_raw_ledger_guard();
CREATE FUNCTION factory_packing_delete_allowed(s bigint,p bigint) RETURNS boolean
 LANGUAGE sql SECURITY DEFINER SET search_path FROM CURRENT AS $$
 SELECT EXISTS(SELECT 1 FROM factory_packing_delete_scope WHERE backend=pg_backend_pid()
 AND transaction_id=txid_current() AND shop_id=s AND production_id=p)
$$;
REVOKE ALL ON FUNCTION factory_packing_delete_allowed(bigint,bigint) FROM PUBLIC;

CREATE OR REPLACE FUNCTION factory_finished_movement_guard() RETURNS trigger
 LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
BEGIN
 IF TG_OP='DELETE' AND TG_TABLE_NAME IN ('factory_production_consumptions','factory_production_outputs') THEN
  IF factory_packing_delete_allowed(OLD.shop_id,OLD.production_id) THEN RETURN OLD; END IF;
 END IF;
 RAISE EXCEPTION 'Finished stock movements are immutable';
END $$;
CREATE OR REPLACE FUNCTION factory_production_guard() RETURNS trigger
 LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$ BEGIN
 IF TG_OP='DELETE' AND factory_packing_delete_allowed(OLD.shop_id,OLD.id) THEN RETURN OLD; END IF;
 IF TG_OP='DELETE' OR OLD.status<>'DRAFT' THEN RAISE EXCEPTION 'Production history is immutable'; END IF;
 IF (NEW.shop_id,NEW.sheet_id,NEW.item_id,NEW.source_version,NEW.warehouse_id,NEW.location_id,NEW.source_batch,NEW.source_receiving_id,NEW.snapshot,NEW.barcode,NEW.currency,NEW.sale_unit,NEW.output_package_base_quantity,NEW.production_number,NEW.created_by,NEW.created_at)
 IS DISTINCT FROM (OLD.shop_id,OLD.sheet_id,OLD.item_id,OLD.source_version,OLD.warehouse_id,OLD.location_id,OLD.source_batch,OLD.source_receiving_id,OLD.snapshot,OLD.barcode,OLD.currency,OLD.sale_unit,OLD.output_package_base_quantity,OLD.production_number,OLD.created_by,OLD.created_at)
 THEN RAISE EXCEPTION 'Production source snapshot is immutable'; END IF; RETURN NEW;
END $$;

CREATE FUNCTION factory_delete_packing_product(s bigint,actor bigint,sh bigint,i bigint,v bigint,w bigint,l bigint,request jsonb,reason text)
 RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
DECLARE b factory_finished_balances; bulk factory_bulk_balances;
 ids bigint[]; versions jsonb; snapshots jsonb; reversal jsonb:='[]'; r record;
 total numeric; inbound numeric; consumed numeric; batch_key text:=request->>'batch';
BEGIN
 IF s IS NULL OR actor IS NULL OR sh<=0 OR i<=0 OR v<0 OR w<=0 OR l<=0 OR batch_key IS NULL
 OR length(batch_key) NOT BETWEEN 1 AND 100 OR batch_key<>upper(trim(batch_key)) OR length(reason)>1000
 OR jsonb_typeof(request->'productions') IS DISTINCT FROM 'array' THEN
  RAISE EXCEPTION 'Invalid deletion request' USING ERRCODE='22023'; END IF;
 -- The service supplies actor and tenant from its validated principal, never HTTP data.
 IF NOT EXISTS(SELECT 1 FROM users u JOIN shops x ON x.id=u.shop_id WHERE u.id=actor AND u.shop_id=s AND u.roles='ADMIN' AND x.business_type='FACTORY') THEN
  RAISE EXCEPTION 'Factory owner required' USING ERRCODE='42501'; END IF;
 PERFORM pg_advisory_xact_lock(s);
 -- Same order as Production: parent Production, sorted Bulk rows, finished row.
 PERFORM 1 FROM factory_productions WHERE shop_id=s AND item_id=i AND source_version=v
 AND warehouse_id=w AND location_id=l AND normalized_batch=batch_key ORDER BY id FOR UPDATE;
 SELECT array_agg(id ORDER BY id),jsonb_agg(jsonb_build_object('id',id,'version',version) ORDER BY id),jsonb_agg(to_jsonb(fp) ORDER BY id)
 INTO ids,versions,snapshots FROM factory_productions fp WHERE shop_id=s AND sheet_id=sh AND item_id=i AND source_version=v
 AND warehouse_id=w AND location_id=l AND normalized_batch=batch_key AND status='CONFIRMED';
 IF ids IS NULL THEN RAISE EXCEPTION 'PACKING_PRODUCT_NOT_FOUND' USING ERRCODE='P0002'; END IF;
 IF versions IS DISTINCT FROM (SELECT jsonb_agg(e ORDER BY (e->>'id')::bigint) FROM jsonb_array_elements(request->'productions') e) THEN
  RAISE EXCEPTION 'STALE_VERSION' USING ERRCODE='23514'; END IF;
 FOR r IN SELECT DISTINCT source_batch FROM factory_productions WHERE shop_id=s AND id=ANY(ids) ORDER BY source_batch LOOP
  PERFORM 1 FROM factory_bulk_balances WHERE shop_id=s AND item_id=i AND source_version=v AND warehouse_id=w AND location_id=l AND batch=r.source_batch FOR UPDATE;
 END LOOP;
 SELECT * INTO b FROM factory_finished_balances WHERE shop_id=s AND sheet_id=sh AND item_id=i AND source_version=v
 AND warehouse_id=w AND location_id=l AND batch=batch_key FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'PACKING_PRODUCT_STOCK_CONFLICT' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM factory_dispatch_movements WHERE shop_id=s AND (production_id=ANY(ids) OR (item_id,source_version,warehouse_id,location_id,batch)=(i,v,w,l,batch_key))) THEN
  RAISE EXCEPTION 'PACKING_PRODUCT_DISPATCHED' USING ERRCODE='23514'; END IF;
 IF EXISTS(SELECT 1 FROM factory_sale_movements WHERE shop_id=s AND production_id=ANY(ids)) THEN
  RAISE EXCEPTION 'PACKING_PRODUCT_SOLD' USING ERRCODE='23514'; END IF;
 IF b.reserved_quantity<>0 OR EXISTS(SELECT 1 FROM factory_order_reservations WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,batch)=(i,v,w,l,batch_key))
 OR EXISTS(SELECT 1 FROM factory_orders o CROSS JOIN LATERAL jsonb_array_elements(
  coalesce(o.document->'lines','[]'::jsonb)||coalesce(o.import_payload->'lines','[]'::jsonb)) e WHERE o.shop_id=s
 AND e->>'costingItemId'=i::text AND e->>'sourceVersion'=v::text AND e->>'warehouseId'=w::text AND e->>'locationId'=l::text AND upper(trim(e->>'batch'))=batch_key) THEN
  RAISE EXCEPTION 'PACKING_PRODUCT_REFERENCED' USING ERRCODE='23514'; END IF;
 -- Recorded waste cannot be physically credited back as usable Bulk stock.
 IF EXISTS(SELECT 1 FROM factory_productions WHERE shop_id=s AND id=ANY(ids) AND actual_waste_quantity<>0)
 OR EXISTS(SELECT 1 FROM factory_pos_mappings WHERE shop_id=s AND production_id=ANY(ids))
 OR EXISTS(SELECT 1 FROM factory_receivings WHERE shop_id=s AND stock_kind='FINISHED' AND (item_id,source_version,warehouse_id,location_id,normalized_batch)=(i,v,w,l,batch_key))
 OR EXISTS(SELECT 1 FROM factory_warehouse_archives WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,batch)=(i,v,w,l,batch_key))
 OR EXISTS(SELECT 1 FROM factory_productions WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,normalized_batch)=(i,v,w,l,batch_key) AND NOT id=ANY(ids)) THEN
  RAISE EXCEPTION 'PACKING_PRODUCT_IMMUTABLE_DEPENDENCY' USING ERRCODE='23514'; END IF;
 SELECT sum(quantity) INTO total FROM factory_production_outputs WHERE shop_id=s AND production_id=ANY(ids);
 IF total IS DISTINCT FROM b.quantity OR EXISTS(SELECT 1 FROM factory_productions fp
 LEFT JOIN factory_production_outputs o ON o.shop_id=fp.shop_id AND o.production_id=fp.id
 LEFT JOIN factory_production_consumptions c ON c.shop_id=fp.shop_id AND c.production_id=fp.id
 WHERE fp.shop_id=s AND fp.id=ANY(ids) AND (o.quantity IS DISTINCT FROM fp.actual_output_quantity OR c.quantity IS DISTINCT FROM fp.consumed_base_quantity
 OR fp.currency<>b.currency OR fp.sale_unit<>b.sale_unit)) THEN
  RAISE EXCEPTION 'PACKING_PRODUCT_STOCK_CONFLICT' USING ERRCODE='23514'; END IF;
 FOR r IN SELECT source_batch,sum(c.quantity) quantity FROM factory_productions fp JOIN factory_production_consumptions c ON c.shop_id=fp.shop_id AND c.production_id=fp.id
 WHERE fp.shop_id=s AND fp.id=ANY(ids) GROUP BY source_batch ORDER BY source_batch LOOP
  SELECT * INTO bulk FROM factory_bulk_balances WHERE shop_id=s AND item_id=i AND source_version=v AND warehouse_id=w AND location_id=l AND batch=r.source_batch;
  IF NOT FOUND THEN RAISE EXCEPTION 'PACKING_PRODUCT_STOCK_CONFLICT' USING ERRCODE='23514'; END IF;
  IF EXISTS(SELECT 1 FROM factory_productions fp WHERE fp.shop_id=s AND fp.id=ANY(ids) AND fp.source_batch=r.source_batch
   AND (fp.currency IS DISTINCT FROM bulk.currency
    OR fp.snapshot->'bulk'->>'baseUnit' IS DISTINCT FROM bulk.base_unit
    OR fp.snapshot->'bulk'->>'packageUnit' IS DISTINCT FROM bulk.package_unit
    OR (fp.snapshot->'bulk'->>'quantityPerPackage')::numeric IS DISTINCT FROM bulk.quantity_per_package)) THEN
   RAISE EXCEPTION 'PACKING_PRODUCT_STOCK_CONFLICT' USING ERRCODE='23514'; END IF;
  SELECT coalesce(sum(m.quantity),0) INTO inbound FROM factory_bulk_movements m JOIN factory_receivings rr ON rr.shop_id=m.shop_id AND rr.id=m.receiving_id
  WHERE rr.shop_id=s AND rr.status='CONFIRMED' AND (rr.item_id,rr.source_version,rr.warehouse_id,rr.location_id,rr.normalized_batch)=(i,v,w,l,r.source_batch);
  SELECT coalesce(sum(c.quantity),0) INTO consumed FROM factory_production_consumptions c JOIN factory_productions fp ON fp.shop_id=c.shop_id AND fp.id=c.production_id
  WHERE fp.shop_id=s AND (fp.item_id,fp.source_version,fp.warehouse_id,fp.location_id,fp.source_batch)=(i,v,w,l,r.source_batch);
  IF bulk.quantity<>inbound-consumed OR bulk.sheet_id<>sh OR bulk.quantity+r.quantity>=1e30 THEN
   RAISE EXCEPTION 'PACKING_PRODUCT_STOCK_CONFLICT' USING ERRCODE='23514'; END IF;
  reversal:=reversal||jsonb_build_array(jsonb_build_object('batch',r.source_batch,'before',bulk.quantity,'restored',r.quantity,'after',bulk.quantity+r.quantity));
 END LOOP;
 INSERT INTO factory_packing_product_deletions(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,batch,product_name,barcode,previous_finished_stock,productions,inventory_reversal,deleted_by,reason)
 VALUES(s,sh,i,v,w,l,batch_key,snapshots->0->'snapshot'->>'productName',snapshots->0->>'barcode',b.quantity,snapshots,reversal,actor,reason);
 INSERT INTO factory_packing_delete_scope SELECT pg_backend_pid(),txid_current(),s,unnest(ids);
 FOR r IN SELECT * FROM jsonb_array_elements(reversal) LOOP
  UPDATE factory_bulk_balances SET quantity=quantity+(r.value->>'restored')::numeric
  WHERE shop_id=s AND item_id=i AND source_version=v AND warehouse_id=w AND location_id=l AND batch=r.value->>'batch';
 END LOOP;
 -- Emit the normal transactional stock invalidation before removing the balance.
 UPDATE factory_finished_balances SET quantity=0 WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,batch)=(i,v,w,l,batch_key);
 DELETE FROM factory_production_outputs WHERE shop_id=s AND production_id=ANY(ids);
 DELETE FROM factory_production_consumptions WHERE shop_id=s AND production_id=ANY(ids);
 DELETE FROM factory_productions WHERE shop_id=s AND id=ANY(ids);
 DELETE FROM factory_finished_balances WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,batch)=(i,v,w,l,batch_key);
 DELETE FROM factory_packing_delete_scope WHERE backend=pg_backend_pid() AND transaction_id=txid_current() AND shop_id=s;
 RETURN jsonb_build_object('deleted',true,'costingItemId',i,'sourceVersion',v,'warehouseId',w,'locationId',l,'batch',batch_key);
END $$;
-- Explicit grant to the migration/application owner only. Separate runtime roles
-- must receive EXECUTE on this one operation; never grant scope/audit writes.
REVOKE ALL ON FUNCTION factory_delete_packing_product(bigint,bigint,bigint,bigint,bigint,bigint,bigint,jsonb,text) FROM PUBLIC;
CREATE OR REPLACE VIEW factory_packing_stock AS
 SELECT b.*,r.id AS representative_production_id,r.snapshot,r.barcode,
 (SELECT jsonb_agg(jsonb_build_object('id',p.production_id,'number',fp.production_number,'version',fp.version) ORDER BY p.production_id)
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

-- Pin trusted schema resolution, including pg_temp last to prevent temporary-table
-- shadowing inside SECURITY DEFINER functions. Do not inherit caller search_path.
DO $$ DECLARE signature text; BEGIN
 FOREACH signature IN ARRAY ARRAY[
 'factory_packing_delete_allowed(bigint,bigint)',
 'factory_finished_movement_guard()',
 'factory_production_guard()',
 'factory_delete_packing_product(bigint,bigint,bigint,bigint,bigint,bigint,bigint,jsonb,text)'] LOOP
  EXECUTE format('ALTER FUNCTION %s SET search_path TO pg_catalog, %I, pg_temp',signature,current_schema());
 END LOOP;
END $$;
CREATE TRIGGER factory_packing_delete_audit_no_truncate BEFORE TRUNCATE ON factory_packing_product_deletions
 FOR EACH STATEMENT EXECUTE FUNCTION factory_raw_ledger_guard();
