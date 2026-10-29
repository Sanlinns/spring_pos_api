-- Unified Factory deletion: no trigger disabling, no caller-controlled GUC bypass.
CREATE TABLE factory_deletion_audit (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, shop_id bigint NOT NULL,
 module text NOT NULL, record_id bigint NOT NULL, operation text NOT NULL DEFAULT 'DELETE',
 actor_id bigint NOT NULL, reason varchar(1000), deleted_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 snapshot jsonb NOT NULL, inventory jsonb NOT NULL DEFAULT '[]'
);
REVOKE ALL ON factory_deletion_audit FROM PUBLIC;
CREATE TRIGGER factory_deletion_audit_immutable BEFORE UPDATE OR DELETE ON factory_deletion_audit
 FOR EACH ROW EXECUTE FUNCTION factory_raw_ledger_guard();
CREATE TRIGGER factory_deletion_audit_no_truncate BEFORE TRUNCATE ON factory_deletion_audit
 FOR EACH STATEMENT EXECUTE FUNCTION factory_raw_ledger_guard();
CREATE TABLE factory_deletion_scope (
 backend integer NOT NULL, xid bigint NOT NULL, shop_id bigint NOT NULL,
 receiving_id bigint NOT NULL, PRIMARY KEY(backend,xid,shop_id,receiving_id)
);
REVOKE ALL ON factory_deletion_scope FROM PUBLIC;
CREATE TABLE factory_deletion_retries (
 shop_id bigint NOT NULL, request_id uuid NOT NULL, actor_id bigint NOT NULL,
 payload jsonb NOT NULL, response jsonb NOT NULL, PRIMARY KEY(shop_id,request_id)
);
REVOKE ALL ON factory_deletion_retries FROM PUBLIC;
CREATE TRIGGER factory_deletion_retries_immutable BEFORE UPDATE OR DELETE ON factory_deletion_retries
 FOR EACH ROW EXECUTE FUNCTION factory_raw_ledger_guard();
CREATE FUNCTION factory_receipt_delete_allowed(s bigint,r bigint) RETURNS boolean
 LANGUAGE sql SECURITY DEFINER SET search_path FROM CURRENT AS $$
 SELECT EXISTS(SELECT 1 FROM factory_deletion_scope WHERE backend=pg_backend_pid()
 AND xid=txid_current() AND shop_id=s AND receiving_id=r)
$$;
REVOKE ALL ON FUNCTION factory_receipt_delete_allowed(bigint,bigint) FROM PUBLIC;
ALTER TABLE factory_warehouses ADD COLUMN version bigint NOT NULL DEFAULT 0 CHECK(version>=0);
ALTER TABLE factory_locations ADD COLUMN version bigint NOT NULL DEFAULT 0 CHECK(version>=0);
CREATE FUNCTION factory_place_version() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 NEW.version:=OLD.version+1; RETURN NEW; END $$;
CREATE TRIGGER factory_warehouse_version BEFORE UPDATE ON factory_warehouses FOR EACH ROW EXECUTE FUNCTION factory_place_version();
CREATE TRIGGER factory_location_version BEFORE UPDATE ON factory_locations FOR EACH ROW EXECUTE FUNCTION factory_place_version();
-- A child edit also invalidates a preview of its whole warehouse.
CREATE FUNCTION factory_location_parent_version() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='DELETE' THEN UPDATE factory_warehouses SET version=version+1 WHERE shop_id=OLD.shop_id AND id=OLD.warehouse_id; RETURN OLD; END IF;
 UPDATE factory_warehouses SET version=version+1 WHERE shop_id=NEW.shop_id AND id=NEW.warehouse_id; RETURN NEW;
END $$;
CREATE TRIGGER factory_location_parent_version AFTER INSERT OR UPDATE OR DELETE ON factory_locations FOR EACH ROW EXECUTE FUNCTION factory_location_parent_version();
CREATE OR REPLACE FUNCTION factory_receiving_guard() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
BEGIN
 IF TG_OP='DELETE' AND factory_receipt_delete_allowed(OLD.shop_id,OLD.id) THEN RETURN OLD; END IF;
 IF TG_OP='DELETE' OR OLD.status<>'DRAFT' THEN RAISE EXCEPTION 'Receiving history is immutable'; END IF;
 IF (NEW.shop_id,NEW.sheet_id,NEW.item_id,NEW.source_version,NEW.snapshot,NEW.expected_quantity,NEW.cost_per_unit,NEW.currency,NEW.sale_unit,NEW.barcode,NEW.created_by,NEW.created_at,NEW.receiving_number,NEW.stock_kind)
 IS DISTINCT FROM (OLD.shop_id,OLD.sheet_id,OLD.item_id,OLD.source_version,OLD.snapshot,OLD.expected_quantity,OLD.cost_per_unit,OLD.currency,OLD.sale_unit,OLD.barcode,OLD.created_by,OLD.created_at,OLD.receiving_number,OLD.stock_kind)
 THEN RAISE EXCEPTION 'Receiving source snapshot is immutable'; END IF;
 RETURN NEW;
END $$;


CREATE OR REPLACE FUNCTION factory_bulk_details_guard() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
DECLARE r factory_receivings; BEGIN
 IF TG_OP='DELETE' AND factory_receipt_delete_allowed(OLD.shop_id,OLD.receiving_id) THEN RETURN OLD; END IF;
 SELECT * INTO r FROM factory_receivings WHERE shop_id=OLD.shop_id AND id=OLD.receiving_id FOR UPDATE;
 IF TG_OP='DELETE' OR r.status<>'DRAFT' OR (NEW.shop_id,NEW.receiving_id) IS DISTINCT FROM (OLD.shop_id,OLD.receiving_id)
 THEN RAISE EXCEPTION 'Bulk receiving history is immutable'; END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION factory_finished_movement_guard() RETURNS trigger
 LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
BEGIN
 IF TG_OP='DELETE' AND TG_TABLE_NAME IN ('factory_finished_movements','factory_bulk_movements') THEN
  IF factory_receipt_delete_allowed(OLD.shop_id,OLD.receiving_id) THEN RETURN OLD; END IF;
 END IF;
 IF TG_OP='DELETE' AND TG_TABLE_NAME IN ('factory_production_consumptions','factory_production_outputs') THEN
  IF factory_packing_delete_allowed(OLD.shop_id,OLD.production_id) THEN RETURN OLD; END IF;
 END IF;
 RAISE EXCEPTION 'Finished stock movements are immutable';
END $$;

CREATE FUNCTION factory_manage_packing_product(s bigint,actor bigint,sh bigint,i bigint,v bigint,w bigint,l bigint,request jsonb,reason text,preview boolean,target bigint DEFAULT NULL)
 RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
DECLARE b factory_finished_balances; bulk factory_bulk_balances;
 ids bigint[]; versions jsonb; snapshots jsonb; reversal jsonb:='[]'; r record;
 total numeric; stock_total numeric; inbound numeric; consumed numeric; batch_key text:=request->>'batch';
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
 SELECT array_agg(id ORDER BY id),jsonb_agg(jsonb_build_object('id',id,'version',version) ORDER BY id),jsonb_agg(to_jsonb(fp)||jsonb_build_object('consumption',(SELECT to_jsonb(c) FROM factory_production_consumptions c WHERE c.shop_id=fp.shop_id AND c.production_id=fp.id),'output',(SELECT to_jsonb(o) FROM factory_production_outputs o WHERE o.shop_id=fp.shop_id AND o.production_id=fp.id)) ORDER BY id)
 INTO ids,versions,snapshots FROM factory_productions fp WHERE shop_id=s AND sheet_id=sh AND item_id=i AND source_version=v
 AND warehouse_id=w AND location_id=l AND normalized_batch=batch_key AND status='CONFIRMED' AND (target IS NULL OR id=target);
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
 IF EXISTS(SELECT 1 FROM factory_sale_movements m JOIN factory_productions fp ON fp.shop_id=m.shop_id AND fp.id=m.production_id WHERE fp.shop_id=s AND (fp.item_id,fp.source_version,fp.warehouse_id,fp.location_id,fp.normalized_batch)=(i,v,w,l,batch_key)) THEN
  RAISE EXCEPTION 'PACKING_PRODUCT_SOLD' USING ERRCODE='23514'; END IF;
 IF b.reserved_quantity<>0 OR EXISTS(SELECT 1 FROM factory_order_reservations WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,batch)=(i,v,w,l,batch_key))
 OR EXISTS(SELECT 1 FROM factory_orders o CROSS JOIN LATERAL jsonb_array_elements(
  coalesce(o.document->'lines','[]'::jsonb)||coalesce(o.import_payload->'lines','[]'::jsonb)) e WHERE o.shop_id=s
 AND e->>'costingItemId'=i::text AND e->>'sourceVersion'=v::text AND e->>'warehouseId'=w::text AND e->>'locationId'=l::text AND upper(trim(e->>'batch'))=batch_key) THEN
  RAISE EXCEPTION 'PACKING_PRODUCT_REFERENCED' USING ERRCODE='23514'; END IF;
 -- Recorded waste cannot be physically credited back as usable Bulk stock.
 IF EXISTS(SELECT 1 FROM factory_productions WHERE shop_id=s AND id=ANY(ids) AND actual_waste_quantity<>0)
 OR EXISTS(SELECT 1 FROM factory_pos_mappings m JOIN factory_productions fp ON fp.shop_id=m.shop_id AND fp.id=m.production_id WHERE fp.shop_id=s AND (fp.item_id,fp.source_version,fp.warehouse_id,fp.location_id,fp.normalized_batch)=(i,v,w,l,batch_key))
 OR EXISTS(SELECT 1 FROM factory_receivings WHERE shop_id=s AND stock_kind='FINISHED' AND (item_id,source_version,warehouse_id,location_id,normalized_batch)=(i,v,w,l,batch_key))
 OR EXISTS(SELECT 1 FROM factory_warehouse_archives WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,batch)=(i,v,w,l,batch_key))
 OR EXISTS(SELECT 1 FROM factory_productions WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,normalized_batch)=(i,v,w,l,batch_key) AND NOT id=ANY(ids) AND (target IS NULL OR status<>'CONFIRMED')) THEN
  RAISE EXCEPTION 'PACKING_PRODUCT_IMMUTABLE_DEPENDENCY' USING ERRCODE='23514'; END IF;
 SELECT sum(quantity) INTO total FROM factory_production_outputs WHERE shop_id=s AND production_id=ANY(ids);
 SELECT sum(o.quantity) INTO stock_total FROM factory_production_outputs o JOIN factory_productions fp ON fp.shop_id=o.shop_id AND fp.id=o.production_id WHERE fp.shop_id=s AND (fp.item_id,fp.source_version,fp.warehouse_id,fp.location_id,fp.normalized_batch)=(i,v,w,l,batch_key);
 IF stock_total IS DISTINCT FROM b.quantity OR EXISTS(SELECT 1 FROM factory_productions fp
 LEFT JOIN factory_production_outputs o ON o.shop_id=fp.shop_id AND o.production_id=fp.id
 LEFT JOIN factory_production_consumptions c ON c.shop_id=fp.shop_id AND c.production_id=fp.id
 WHERE fp.shop_id=s AND (fp.item_id,fp.source_version,fp.warehouse_id,fp.location_id,fp.normalized_batch)=(i,v,w,l,batch_key)
 AND (o.quantity IS DISTINCT FROM fp.actual_output_quantity OR c.quantity IS DISTINCT FROM fp.consumed_base_quantity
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
 IF preview THEN RETURN jsonb_build_object('allowed',true,'records',jsonb_build_object('factory_productions',to_jsonb(ids),'factory_production_outputs',to_jsonb(ids),'factory_production_consumptions',to_jsonb(ids),'factory_finished_balances',CASE WHEN b.quantity=total THEN jsonb_build_array(jsonb_build_object('itemId',i,'sourceVersion',v,'warehouseId',w,'locationId',l,'batch',batch_key)) ELSE '[]'::jsonb END),'identity',jsonb_build_object('costingSheetId',sh,'costingItemId',i,'sourceVersion',v,'warehouseId',w,'locationId',l,'batch',batch_key,'productions',versions),'inventory',jsonb_build_object('finishedBefore',b.quantity,'finishedReduction',total,'finishedAfter',b.quantity-total,'bulk',reversal)); END IF;
 INSERT INTO factory_packing_product_deletions(shop_id,sheet_id,item_id,source_version,warehouse_id,location_id,batch,product_name,barcode,previous_finished_stock,productions,inventory_reversal,deleted_by,reason)
 VALUES(s,sh,i,v,w,l,batch_key,snapshots->0->'snapshot'->>'productName',snapshots->0->>'barcode',b.quantity,snapshots,reversal,actor,reason);
 INSERT INTO factory_packing_delete_scope SELECT pg_backend_pid(),txid_current(),s,unnest(ids);
 FOR r IN SELECT * FROM jsonb_array_elements(reversal) LOOP
  UPDATE factory_bulk_balances SET quantity=quantity+(r.value->>'restored')::numeric
  WHERE shop_id=s AND item_id=i AND source_version=v AND warehouse_id=w AND location_id=l AND batch=r.value->>'batch';
 END LOOP;
 -- Emit the normal transactional stock invalidation before removing the balance.
 UPDATE factory_finished_balances SET quantity=quantity-total WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,batch)=(i,v,w,l,batch_key);
 DELETE FROM factory_production_outputs WHERE shop_id=s AND production_id=ANY(ids);
 DELETE FROM factory_production_consumptions WHERE shop_id=s AND production_id=ANY(ids);
 DELETE FROM factory_productions WHERE shop_id=s AND id=ANY(ids);
 DELETE FROM factory_finished_balances WHERE quantity=0 AND shop_id=s AND (item_id,source_version,warehouse_id,location_id,batch)=(i,v,w,l,batch_key);
 DELETE FROM factory_packing_delete_scope WHERE backend=pg_backend_pid() AND transaction_id=txid_current() AND shop_id=s;
 RETURN jsonb_build_object('deleted',true,'costingItemId',i,'sourceVersion',v,'warehouseId',w,'locationId',l,'batch',batch_key);
END $$;

REVOKE ALL ON FUNCTION factory_manage_packing_product(bigint,bigint,bigint,bigint,bigint,bigint,bigint,jsonb,text,boolean,bigint) FROM PUBLIC;
-- Keep the existing endpoint and result intact; all V53 protections still run.
CREATE OR REPLACE FUNCTION factory_delete_packing_product(s bigint,actor bigint,sh bigint,i bigint,v bigint,w bigint,l bigint,request jsonb,reason text)
 RETURNS jsonb LANGUAGE sql SECURITY DEFINER SET search_path FROM CURRENT AS $$
 SELECT factory_manage_packing_product(s,actor,sh,i,v,w,l,request,reason,false,NULL)
$$;

-- Private shared costing validator. Called by unified and legacy deletion paths.
CREATE FUNCTION factory_costing_delete_snapshot(s bigint,sh bigint,it bigint) RETURNS jsonb
 LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
DECLARE head jsonb; items jsonb;
BEGIN
 SELECT to_jsonb(c) INTO head FROM factory_costing_sheets c WHERE shop_id=s AND id=sh FOR UPDATE;
 IF head IS NULL THEN RAISE EXCEPTION 'RECORD_NOT_FOUND' USING ERRCODE='P0002'; END IF;
 PERFORM 1 FROM factory_costing_items WHERE costing_sheet_id=sh AND (it IS NULL OR id=it) ORDER BY id FOR UPDATE;
 SELECT coalesce(jsonb_agg(to_jsonb(c) ORDER BY id),'[]') INTO items FROM factory_costing_items c WHERE costing_sheet_id=sh AND (it IS NULL OR id=it);
 IF it IS NOT NULL AND jsonb_array_length(items)=0 THEN RAISE EXCEPTION 'RECORD_NOT_FOUND' USING ERRCODE='P0002'; END IF;
 IF EXISTS(SELECT 1 FROM (
  SELECT shop_id,sheet_id,item_id FROM factory_receivings UNION ALL SELECT shop_id,sheet_id,item_id FROM factory_productions
  UNION ALL SELECT shop_id,sheet_id,item_id FROM factory_finished_balances UNION ALL SELECT shop_id,sheet_id,item_id FROM factory_bulk_balances
  UNION ALL SELECT shop_id,sheet_id,item_id FROM factory_raw_costing_mappings
  UNION ALL SELECT shop_id,sheet_id,NULL::bigint FROM factory_raw_receiving_batches
  UNION ALL SELECT shop_id,sheet_id,item_id FROM factory_packing_product_deletions
 ) d WHERE d.shop_id=s AND d.sheet_id=sh AND (it IS NULL OR d.item_id=it OR d.item_id IS NULL))
 OR EXISTS(SELECT 1 FROM factory_deletion_audit a WHERE a.shop_id=s AND a.module IN ('receivings','productions')
  AND a.snapshot->'record'->>'sheet_id'=sh::text AND (it IS NULL OR a.snapshot->'record'->>'item_id'=it::text))
 OR EXISTS(SELECT 1 FROM factory_orders o CROSS JOIN LATERAL jsonb_array_elements(coalesce(o.document->'lines','[]')||coalesce(o.import_payload->'lines','[]')) e
  WHERE o.shop_id=s AND e->>'costingSheetId'=sh::text AND (it IS NULL OR e->>'costingItemId'=it::text)) THEN
  RAISE EXCEPTION 'COSTING_REFERENCED' USING ERRCODE='23514'; END IF;
 RETURN jsonb_build_object('sheet',head,'items',items);
END $$;
REVOKE ALL ON FUNCTION factory_costing_delete_snapshot(bigint,bigint,bigint) FROM PUBLIC;
CREATE FUNCTION factory_audit_costing_delete(s bigint,actor bigint,sh bigint,it bigint) RETURNS bigint
 LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
DECLARE snap jsonb; audit_id bigint;
BEGIN
 PERFORM pg_advisory_xact_lock(s);
 IF NOT EXISTS(SELECT 1 FROM users u JOIN shops x ON x.id=u.shop_id WHERE u.id=actor AND u.shop_id=s AND u.roles='ADMIN' AND x.business_type='FACTORY') THEN
  RAISE EXCEPTION 'FORBIDDEN' USING ERRCODE='42501'; END IF;
 snap:=factory_costing_delete_snapshot(s,sh,it);
 INSERT INTO factory_deletion_audit(shop_id,module,record_id,actor_id,snapshot) VALUES(s,CASE WHEN it IS NULL THEN 'costings' ELSE 'costing-items' END,coalesce(it,sh),actor,snap) RETURNING id INTO audit_id;
 RETURN audit_id;
END $$;
REVOKE ALL ON FUNCTION factory_audit_costing_delete(bigint,bigint,bigint,bigint) FROM PUBLIC;

CREATE FUNCTION factory_manage_delete(s bigint,actor bigint,kind text,rid bigint,expected bigint,key jsonb,reason text,preview boolean)
 RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
DECLARE tab text; snap jsonb; saved jsonb; records jsonb; inventory jsonb:='[]'; plan jsonb;
 receipt factory_receivings; prod factory_productions; stock jsonb; qty numeric; movement numeric; audit_id bigint;
 sh bigint; loc bigint; wh bigint; current_version bigint; source_key jsonb; item bigint; result jsonb; movement_snapshot jsonb;
BEGIN
 IF s IS NULL OR actor IS NULL OR rid IS NULL OR rid<=0 OR length(reason)>1000 OR preview IS NULL OR (NOT preview AND (expected IS NULL OR expected<0)) THEN
  RAISE EXCEPTION 'INVALID_REQUEST' USING ERRCODE='22023'; END IF;
 IF NOT EXISTS(SELECT 1 FROM users u JOIN shops x ON x.id=u.shop_id WHERE u.id=actor AND u.shop_id=s AND u.roles='ADMIN' AND x.business_type='FACTORY') THEN
  RAISE EXCEPTION 'FORBIDDEN' USING ERRCODE='42501'; END IF;
 PERFORM pg_advisory_xact_lock(s);
 IF kind='packing-products' THEN
  IF key->>'costingItemId' IS DISTINCT FROM rid::text OR key->>'batch' IS NULL THEN RAISE EXCEPTION 'INVALID_REQUEST' USING ERRCODE='22023'; END IF;
  IF preview THEN
   SELECT jsonb_agg(jsonb_build_object('id',id,'version',version) ORDER BY id) INTO source_key FROM factory_productions
   WHERE shop_id=s AND item_id=rid AND sheet_id=(key->>'costingSheetId')::bigint AND source_version=(key->>'sourceVersion')::bigint
   AND warehouse_id=(key->>'warehouseId')::bigint AND location_id=(key->>'locationId')::bigint AND normalized_batch=upper(trim(key->>'batch')) AND status='CONFIRMED';
   key:=key||jsonb_build_object('productions',coalesce(source_key,'[]'));
  END IF;
  RETURN factory_manage_packing_product(s,actor,(key->>'costingSheetId')::bigint,rid,(key->>'sourceVersion')::bigint,
   (key->>'warehouseId')::bigint,(key->>'locationId')::bigint,key||jsonb_build_object('batch',upper(trim(key->>'batch'))),reason,preview,NULL)
   || CASE WHEN preview THEN jsonb_build_object('module',kind,'id',rid,'version',0) ELSE '{}'::jsonb END;
 END IF;
 tab:=CASE kind WHEN 'warehouses' THEN 'factory_warehouses' WHEN 'locations' THEN 'factory_locations'
  WHEN 'receivings' THEN 'factory_receivings' WHEN 'productions' THEN 'factory_productions' WHEN 'costings' THEN 'factory_costing_sheets' ELSE NULL END;
 IF kind='costing-items' THEN
  SELECT costing_sheet_id INTO sh FROM factory_costing_items WHERE id=rid;
  IF sh IS NULL THEN RAISE EXCEPTION 'RECORD_NOT_FOUND' USING ERRCODE='P0002'; END IF;
  SELECT to_jsonb(c) INTO snap FROM factory_costing_sheets c WHERE shop_id=s AND id=sh FOR UPDATE;
 ELSIF tab IS NULL THEN RAISE EXCEPTION 'INVALID_MODULE' USING ERRCODE='22023';
 ELSE
  -- Table identifier comes exclusively from the fixed whitelist above.
  EXECUTE format('SELECT to_jsonb(t) FROM %I t WHERE shop_id=$1 AND id=$2 FOR UPDATE',tab) INTO snap USING s,rid;
 END IF;
 IF snap IS NULL THEN RAISE EXCEPTION 'RECORD_NOT_FOUND' USING ERRCODE='P0002'; END IF;
 current_version:=(snap->>'version')::bigint;
 IF expected IS NOT NULL AND expected<>current_version THEN RAISE EXCEPTION 'STALE_VERSION' USING ERRCODE='23514'; END IF;
 records:=jsonb_build_object(coalesce(tab,'factory_costing_items'),jsonb_build_array(rid));
 saved:=jsonb_build_object('record',snap);
 IF kind IN ('costings','costing-items') THEN
  saved:=factory_costing_delete_snapshot(s,coalesce(sh,rid),CASE WHEN kind='costing-items' THEN rid ELSE NULL END);
  records:=jsonb_build_object('factory_costing_items',(SELECT coalesce(jsonb_agg((e->>'id')::bigint),'[]') FROM jsonb_array_elements(saved->'items') e));
  IF kind='costings' THEN records:=records||jsonb_build_object('factory_costing_sheets',jsonb_build_array(rid)); END IF;
 ELSIF kind IN ('warehouses','locations') THEN
  wh:=CASE WHEN kind='warehouses' THEN rid ELSE (snap->>'warehouse_id')::bigint END;
  loc:=CASE WHEN kind='locations' THEN rid ELSE NULL END;
  PERFORM 1 FROM factory_locations WHERE shop_id=s AND warehouse_id=wh AND (loc IS NULL OR id=loc) ORDER BY id FOR UPDATE;
  IF EXISTS(SELECT 1 FROM (
   SELECT shop_id,warehouse_id,location_id FROM factory_receivings UNION ALL SELECT shop_id,warehouse_id,location_id FROM factory_productions
   UNION ALL SELECT shop_id,warehouse_id,location_id FROM factory_finished_balances UNION ALL SELECT shop_id,warehouse_id,location_id FROM factory_bulk_balances
   UNION ALL SELECT shop_id,warehouse_id,location_id FROM factory_raw_receivings UNION ALL SELECT shop_id,warehouse_id,location_id FROM factory_raw_lots
   UNION ALL SELECT shop_id,warehouse_id,location_id FROM factory_order_reservations UNION ALL SELECT shop_id,warehouse_id,location_id FROM factory_dispatch_lines
   UNION ALL SELECT shop_id,warehouse_id,location_id FROM factory_dispatch_movements UNION ALL SELECT shop_id,warehouse_id,location_id FROM factory_warehouse_archives
  ) d WHERE d.shop_id=s AND d.warehouse_id=wh AND (loc IS NULL OR d.location_id=loc))
  OR EXISTS(SELECT 1 FROM factory_orders o CROSS JOIN LATERAL jsonb_array_elements(coalesce(o.document->'lines','[]')||coalesce(o.import_payload->'lines','[]')) e
   WHERE o.shop_id=s AND e->>'warehouseId'=wh::text AND (loc IS NULL OR e->>'locationId'=loc::text)) THEN
   RAISE EXCEPTION 'WAREHOUSE_REFERENCED' USING ERRCODE='23514'; END IF;
  SELECT saved||jsonb_build_object('locations',coalesce(jsonb_agg(to_jsonb(t) ORDER BY id),'[]')) INTO saved FROM factory_locations t WHERE shop_id=s AND warehouse_id=wh AND (loc IS NULL OR id=loc);
  records:=records||jsonb_build_object('factory_locations',(SELECT coalesce(jsonb_agg((e->>'id')::bigint),'[]') FROM jsonb_array_elements(saved->'locations') e));
 ELSIF kind='productions' THEN
  SELECT * INTO prod FROM factory_productions WHERE shop_id=s AND id=rid;
  IF prod.status='CONFIRMED' THEN
   source_key:=jsonb_build_object('batch',prod.normalized_batch,'productions',jsonb_build_array(jsonb_build_object('id',rid,'version',prod.version)));
   plan:=factory_manage_packing_product(s,actor,prod.sheet_id,prod.item_id,prod.source_version,prod.warehouse_id,prod.location_id,source_key,reason,true,rid);
   IF preview THEN RETURN plan||jsonb_build_object('module',kind,'id',rid,'version',current_version); END IF;
   INSERT INTO factory_deletion_audit(shop_id,module,record_id,actor_id,reason,snapshot,inventory) VALUES(s,kind,rid,actor,reason,saved,plan->'inventory') RETURNING id INTO audit_id;
   result:=factory_manage_packing_product(s,actor,prod.sheet_id,prod.item_id,prod.source_version,prod.warehouse_id,prod.location_id,source_key,reason,false,rid);
   RETURN result||jsonb_build_object('module',kind,'id',rid,'auditId',audit_id);
  END IF;
  IF EXISTS(SELECT 1 FROM factory_production_outputs WHERE shop_id=s AND production_id=rid)
   OR EXISTS(SELECT 1 FROM factory_production_consumptions WHERE shop_id=s AND production_id=rid)
   OR EXISTS(SELECT 1 FROM factory_pos_mappings WHERE shop_id=s AND production_id=rid)
   OR EXISTS(SELECT 1 FROM factory_sale_movements WHERE shop_id=s AND production_id=rid)
   OR EXISTS(SELECT 1 FROM factory_dispatch_movements WHERE shop_id=s AND production_id=rid) THEN
   RAISE EXCEPTION 'PRODUCTION_REFERENCED' USING ERRCODE='23514'; END IF;
 ELSIF kind='receivings' THEN
  SELECT * INTO receipt FROM factory_receivings WHERE shop_id=s AND id=rid;
  -- Includes historical/draft Production references, and all stock origins sharing the identity.
  IF EXISTS(SELECT 1 FROM factory_productions fp WHERE fp.shop_id=s AND (fp.source_receiving_id=rid OR
   (fp.item_id,fp.source_version,fp.warehouse_id,fp.location_id,CASE WHEN receipt.stock_kind='BULK' THEN fp.source_batch ELSE fp.normalized_batch END)=
   (receipt.item_id,receipt.source_version,receipt.warehouse_id,receipt.location_id,receipt.normalized_batch)))
   OR EXISTS(SELECT 1 FROM factory_pos_mappings WHERE shop_id=s AND receiving_id=rid)
   OR EXISTS(SELECT 1 FROM factory_sale_movements WHERE shop_id=s AND receiving_id=rid)
   OR EXISTS(SELECT 1 FROM factory_order_reservations WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,batch)=(receipt.item_id,receipt.source_version,receipt.warehouse_id,receipt.location_id,receipt.normalized_batch))
   OR EXISTS(SELECT 1 FROM factory_orders o CROSS JOIN LATERAL jsonb_array_elements(coalesce(o.document->'lines','[]')||coalesce(o.import_payload->'lines','[]')) e WHERE o.shop_id=s
    AND e->>'costingItemId'=receipt.item_id::text AND e->>'sourceVersion'=receipt.source_version::text AND e->>'warehouseId'=receipt.warehouse_id::text AND e->>'locationId'=receipt.location_id::text AND upper(trim(e->>'batch'))=receipt.normalized_batch)
   OR EXISTS(SELECT 1 FROM factory_warehouse_archives WHERE shop_id=s AND (item_id,source_version,warehouse_id,location_id,batch)=(receipt.item_id,receipt.source_version,receipt.warehouse_id,receipt.location_id,receipt.normalized_batch)) THEN
   RAISE EXCEPTION 'RECEIVING_REFERENCED' USING ERRCODE='23514'; END IF;
  saved:=saved||jsonb_build_object('bulkDetails',(SELECT coalesce(jsonb_agg(to_jsonb(d)),'[]') FROM factory_bulk_receipt_details d WHERE shop_id=s AND receiving_id=rid));
  records:=records||jsonb_build_object('factory_bulk_receipt_details',CASE WHEN receipt.stock_kind='BULK' THEN jsonb_build_array(rid) ELSE '[]'::jsonb END);
  tab:=CASE WHEN receipt.stock_kind='BULK' THEN 'factory_bulk_movements' ELSE 'factory_finished_movements' END;
  EXECUTE format('SELECT quantity FROM %I WHERE shop_id=$1 AND receiving_id=$2',tab) INTO movement USING s,rid;
  IF receipt.status='CONFIRMED' THEN
   IF EXISTS(SELECT 1 FROM factory_receivings r WHERE r.shop_id=s AND r.id<>rid AND r.stock_kind=receipt.stock_kind
    AND (r.item_id,r.source_version,r.warehouse_id,r.location_id,r.normalized_batch)=(receipt.item_id,receipt.source_version,receipt.warehouse_id,receipt.location_id,receipt.normalized_batch)) THEN
    RAISE EXCEPTION 'RECEIVING_SHARED_STOCK' USING ERRCODE='23514'; END IF;
   qty:=CASE WHEN receipt.stock_kind='BULK' THEN (saved->'bulkDetails'->0->>'base_quantity')::numeric ELSE receipt.actual_quantity END;
   tab:=CASE WHEN receipt.stock_kind='BULK' THEN 'factory_bulk_balances' ELSE 'factory_finished_balances' END;
   EXECUTE format('SELECT to_jsonb(b) FROM %I b WHERE shop_id=$1 AND item_id=$2 AND source_version=$3 AND warehouse_id=$4 AND location_id=$5 AND batch=$6 FOR UPDATE',tab)
    INTO stock USING s,receipt.item_id,receipt.source_version,receipt.warehouse_id,receipt.location_id,receipt.normalized_batch;
   IF qty IS NULL OR movement IS DISTINCT FROM qty OR (stock->>'quantity')::numeric IS DISTINCT FROM qty
    OR (stock->>'sheet_id')::bigint IS DISTINCT FROM receipt.sheet_id OR stock->>'currency' IS DISTINCT FROM receipt.currency
    OR coalesce((stock->>'reserved_quantity')::numeric,0)<>0 THEN
    RAISE EXCEPTION 'STOCK_CONFLICT' USING ERRCODE='23514'; END IF;
   IF receipt.stock_kind='BULK' AND (stock->>'base_unit' IS DISTINCT FROM receipt.snapshot->'bulk'->>'baseUnit'
    OR stock->>'package_unit' IS DISTINCT FROM receipt.snapshot->'bulk'->>'packageUnit'
    OR (stock->>'quantity_per_package')::numeric IS DISTINCT FROM (receipt.snapshot->'bulk'->>'quantityPerPackage')::numeric)
    OR receipt.stock_kind='FINISHED' AND stock->>'sale_unit' IS DISTINCT FROM receipt.sale_unit THEN
    RAISE EXCEPTION 'STOCK_CONFLICT' USING ERRCODE='23514'; END IF;
   saved:=saved||jsonb_build_object('balance',stock,'movement',movement_snapshot);
   inventory:=jsonb_build_array(jsonb_build_object('table',tab,'before',qty,'delta',-qty,'after',0,'itemId',receipt.item_id,'sourceVersion',receipt.source_version,'warehouseId',receipt.warehouse_id,'locationId',receipt.location_id,'batch',receipt.normalized_batch));
   records:=records||jsonb_build_object(tab,jsonb_build_array(stock-'quantity'),CASE WHEN receipt.stock_kind='BULK' THEN 'factory_bulk_movements' ELSE 'factory_finished_movements' END,jsonb_build_array(rid));
  ELSIF movement IS NOT NULL THEN RAISE EXCEPTION 'STOCK_CONFLICT' USING ERRCODE='23514'; END IF;
 END IF;
 plan:=jsonb_build_object('allowed',true,'module',kind,'id',rid,'version',current_version,'records',records,'inventory',inventory);
 IF preview THEN RETURN plan; END IF;
 INSERT INTO factory_deletion_audit(shop_id,module,record_id,actor_id,reason,snapshot,inventory) VALUES(s,kind,rid,actor,reason,saved,inventory) RETURNING id INTO audit_id;
 IF kind='warehouses' THEN
  DELETE FROM factory_locations WHERE shop_id=s AND warehouse_id=rid;
  DELETE FROM factory_warehouses WHERE shop_id=s AND id=rid;
 ELSIF kind='locations' THEN DELETE FROM factory_locations WHERE shop_id=s AND id=rid;
 ELSIF kind='costings' THEN
  -- Explicitly remove only the validated sheet's children; do not rely on cascade.
  DELETE FROM factory_costing_items WHERE costing_sheet_id=rid;
  DELETE FROM factory_costing_sheets WHERE shop_id=s AND id=rid;
 ELSIF kind='costing-items' THEN
  DELETE FROM factory_costing_items WHERE costing_sheet_id=sh AND id=rid;
  UPDATE factory_costing_sheets SET version=version+1,updated_at=now() WHERE shop_id=s AND id=sh;
 ELSIF kind='productions' THEN
  INSERT INTO factory_packing_delete_scope VALUES(pg_backend_pid(),txid_current(),s,rid);
  DELETE FROM factory_productions WHERE shop_id=s AND id=rid;
  DELETE FROM factory_packing_delete_scope WHERE backend=pg_backend_pid() AND transaction_id=txid_current() AND shop_id=s AND production_id=rid;
 ELSIF kind='receivings' THEN
  INSERT INTO factory_deletion_scope VALUES(pg_backend_pid(),txid_current(),s,rid);
  IF receipt.status='CONFIRMED' THEN
   tab:=CASE WHEN receipt.stock_kind='BULK' THEN 'factory_bulk_balances' ELSE 'factory_finished_balances' END;
   EXECUTE format('UPDATE %I SET quantity=0 WHERE shop_id=$1 AND item_id=$2 AND source_version=$3 AND warehouse_id=$4 AND location_id=$5 AND batch=$6',tab)
    USING s,receipt.item_id,receipt.source_version,receipt.warehouse_id,receipt.location_id,receipt.normalized_batch;
   EXECUTE format('DELETE FROM %I WHERE shop_id=$1 AND item_id=$2 AND source_version=$3 AND warehouse_id=$4 AND location_id=$5 AND batch=$6',tab)
    USING s,receipt.item_id,receipt.source_version,receipt.warehouse_id,receipt.location_id,receipt.normalized_batch;
  END IF;
  DELETE FROM factory_bulk_movements WHERE shop_id=s AND receiving_id=rid;
  DELETE FROM factory_finished_movements WHERE shop_id=s AND receiving_id=rid;
  DELETE FROM factory_bulk_receipt_details WHERE shop_id=s AND receiving_id=rid;
  DELETE FROM factory_receivings WHERE shop_id=s AND id=rid;
  DELETE FROM factory_deletion_scope WHERE backend=pg_backend_pid() AND xid=txid_current() AND shop_id=s AND receiving_id=rid;
 END IF;
 RETURN jsonb_build_object('deleted',true,'module',kind,'id',rid,'auditId',audit_id,'cleanupPhotoKeys',CASE WHEN kind IN ('costings','costing-items') THEN (SELECT coalesce(jsonb_agg(k),'[]') FROM jsonb_array_elements(saved->'items') e CROSS JOIN LATERAL (VALUES(e->>'original_image_storage_key'),(e->>'packaged_image_storage_key')) keys(k) WHERE k IS NOT NULL) ELSE '[]'::jsonb END);
END $$;
REVOKE ALL ON FUNCTION factory_manage_delete(bigint,bigint,text,bigint,bigint,jsonb,text,boolean) FROM PUBLIC;
CREATE FUNCTION factory_preview_delete(s bigint,actor bigint,kind text,rid bigint,key jsonb) RETURNS jsonb
 LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
DECLARE message text; packing_identity jsonb;
BEGIN
 IF NOT EXISTS(SELECT 1 FROM users u JOIN shops x ON x.id=u.shop_id WHERE u.id=actor AND u.shop_id=s AND u.roles='ADMIN' AND x.business_type='FACTORY') THEN
  RAISE EXCEPTION 'FORBIDDEN' USING ERRCODE='42501'; END IF;
 IF kind='packing-products' THEN
  SELECT key||jsonb_build_object('productions',coalesce(jsonb_agg(jsonb_build_object('id',id,'version',version) ORDER BY id),'[]')) INTO packing_identity
  FROM factory_productions WHERE shop_id=s AND sheet_id=(key->>'costingSheetId')::bigint AND item_id=rid AND source_version=(key->>'sourceVersion')::bigint
   AND warehouse_id=(key->>'warehouseId')::bigint AND location_id=(key->>'locationId')::bigint AND normalized_batch=upper(trim(key->>'batch')) AND status='CONFIRMED';
 END IF;
 RETURN factory_manage_delete(s,actor,kind,rid,NULL,key,NULL,true);
EXCEPTION WHEN check_violation OR foreign_key_violation THEN
 GET STACKED DIAGNOSTICS message=MESSAGE_TEXT;
 RETURN jsonb_build_object('allowed',false,'module',kind,'id',rid,'code',CASE WHEN SQLSTATE='23503' THEN 'IMMUTABLE_DEPENDENCY' ELSE message END,'records','{}'::jsonb,'inventory','[]'::jsonb,'identity',coalesce(packing_identity,key),'message','Retained history or inconsistent inventory prevents deletion');
END $$;
REVOKE ALL ON FUNCTION factory_preview_delete(bigint,bigint,text,bigint,jsonb) FROM PUBLIC;
CREATE FUNCTION factory_execute_delete(s bigint,actor bigint,kind text,rid bigint,expected bigint,key jsonb,reason text,request_id uuid) RETURNS jsonb
 LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
DECLARE payload jsonb; prior factory_deletion_retries; result jsonb;
BEGIN
 IF request_id IS NULL THEN RAISE EXCEPTION 'INVALID_REQUEST' USING ERRCODE='22023'; END IF;
 IF NOT EXISTS(SELECT 1 FROM users u JOIN shops x ON x.id=u.shop_id WHERE u.id=actor AND u.shop_id=s AND u.roles='ADMIN' AND x.business_type='FACTORY') THEN
  RAISE EXCEPTION 'FORBIDDEN' USING ERRCODE='42501'; END IF;
 PERFORM pg_advisory_xact_lock(s);
 payload:=jsonb_build_object('module',kind,'id',rid,'version',expected,'key',key,'reason',reason);
 SELECT * INTO prior FROM factory_deletion_retries WHERE shop_id=s AND factory_deletion_retries.request_id=factory_execute_delete.request_id;
 IF FOUND THEN
  IF prior.actor_id<>actor OR prior.payload<>payload THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
  RETURN prior.response;
 END IF;
 result:=factory_manage_delete(s,actor,kind,rid,expected,key,reason,false);
 INSERT INTO factory_deletion_retries VALUES(s,request_id,actor,payload,result);
 RETURN result;
END $$;
REVOKE ALL ON FUNCTION factory_execute_delete(bigint,bigint,text,bigint,bigint,jsonb,text,uuid) FROM PUBLIC;

DO $$ DECLARE f record; BEGIN
 FOR f IN SELECT p.oid::regprocedure signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
 WHERE n.nspname=current_schema() AND p.proname IN ('factory_receipt_delete_allowed','factory_receiving_guard','factory_bulk_details_guard','factory_finished_movement_guard',
 'factory_manage_packing_product','factory_delete_packing_product','factory_costing_delete_snapshot','factory_audit_costing_delete','factory_manage_delete','factory_preview_delete','factory_execute_delete') LOOP
  EXECUTE format('ALTER FUNCTION %s SET search_path TO pg_catalog,%I,pg_temp',f.signature,current_schema());
 END LOOP;
END $$;


-- Protect even ordinary SQL deletion of records whose older guards allowed DELETE.
-- Only a matching immutable audit in this backend/transaction authorizes removal.
ALTER TABLE factory_deletion_audit ADD COLUMN transaction_id bigint NOT NULL DEFAULT txid_current(),
 ADD COLUMN backend integer NOT NULL DEFAULT pg_backend_pid();
CREATE FUNCTION factory_audited_entity_delete_guard() RETURNS trigger
 LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
DECLARE tenant bigint; allowed boolean:=false;
BEGIN
 IF TG_TABLE_NAME='factory_costing_items' THEN
  SELECT shop_id INTO tenant FROM factory_costing_sheets WHERE id=OLD.costing_sheet_id;
  SELECT EXISTS(SELECT 1 FROM factory_deletion_audit a CROSS JOIN LATERAL jsonb_array_elements(a.snapshot->'items') e
   WHERE a.shop_id=tenant AND a.module IN ('costings','costing-items') AND a.operation='DELETE'
   AND a.transaction_id=txid_current() AND a.backend=pg_backend_pid() AND e=to_jsonb(OLD)) INTO allowed;
 ELSIF TG_TABLE_NAME='factory_costing_sheets' THEN
  SELECT EXISTS(SELECT 1 FROM factory_deletion_audit a WHERE a.shop_id=OLD.shop_id AND a.module='costings' AND a.record_id=OLD.id
   AND a.operation='DELETE' AND a.transaction_id=txid_current() AND a.backend=pg_backend_pid() AND a.snapshot->'sheet'=to_jsonb(OLD)) INTO allowed;
 ELSIF TG_TABLE_NAME='factory_warehouses' THEN
  SELECT EXISTS(SELECT 1 FROM factory_deletion_audit a WHERE a.shop_id=OLD.shop_id AND a.module='warehouses' AND a.record_id=OLD.id
   AND a.operation='DELETE' AND a.transaction_id=txid_current() AND a.backend=pg_backend_pid()
   AND ((a.snapshot->'record')-'version')=(to_jsonb(OLD)-'version')) INTO allowed;
 ELSE
  SELECT EXISTS(SELECT 1 FROM factory_deletion_audit a WHERE a.shop_id=OLD.shop_id AND a.operation='DELETE'
   AND a.transaction_id=txid_current() AND a.backend=pg_backend_pid() AND
    ((a.module='locations' AND a.record_id=OLD.id AND a.snapshot->'record'=to_jsonb(OLD)) OR
     (a.module='warehouses' AND EXISTS(SELECT 1 FROM jsonb_array_elements(a.snapshot->'locations') e WHERE e=to_jsonb(OLD))))) INTO allowed;
 END IF;
 IF NOT allowed THEN RAISE EXCEPTION 'IMMUTABLE_DEPENDENCY: matching deletion audit required' USING ERRCODE='23514'; END IF;
 RETURN OLD;
END $$;
CREATE TRIGGER factory_costing_sheet_audited_delete BEFORE DELETE ON factory_costing_sheets FOR EACH ROW EXECUTE FUNCTION factory_audited_entity_delete_guard();
CREATE TRIGGER factory_costing_item_audited_delete BEFORE DELETE ON factory_costing_items FOR EACH ROW EXECUTE FUNCTION factory_audited_entity_delete_guard();
CREATE TRIGGER factory_warehouse_audited_delete BEFORE DELETE ON factory_warehouses FOR EACH ROW EXECUTE FUNCTION factory_audited_entity_delete_guard();
CREATE TRIGGER factory_location_audited_delete BEFORE DELETE ON factory_locations FOR EACH ROW EXECUTE FUNCTION factory_audited_entity_delete_guard();
DO $$ BEGIN EXECUTE format('ALTER FUNCTION factory_audited_entity_delete_guard() SET search_path TO pg_catalog,%I,pg_temp',current_schema()); END $$;

