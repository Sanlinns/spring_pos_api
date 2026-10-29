CREATE TABLE factory_packing_product_archives (
 shop_id bigint NOT NULL, item_id bigint NOT NULL, source_version bigint NOT NULL,
 warehouse_id bigint NOT NULL, location_id bigint NOT NULL,batch varchar(100) NOT NULL,
 archived boolean NOT NULL, version bigint NOT NULL CHECK(version>0), actor_id bigint NOT NULL,
 reason varchar(1000) NOT NULL, updated_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(shop_id,item_id,source_version,warehouse_id,location_id,batch)
);
REVOKE ALL ON factory_packing_product_archives FROM PUBLIC;
ALTER VIEW factory_packing_stock RENAME TO factory_packing_stock_all;
CREATE VIEW factory_packing_stock AS SELECT p.* FROM factory_packing_stock_all p WHERE NOT EXISTS(
 SELECT 1 FROM factory_packing_product_archives a WHERE a.shop_id=p.shop_id AND a.item_id=p.item_id AND a.source_version=p.source_version
 AND a.warehouse_id=p.warehouse_id AND a.location_id=p.location_id AND a.batch=p.batch AND a.archived);
CREATE FUNCTION factory_archive_packing_product(s bigint,actor bigint,key jsonb,expected bigint,want boolean,reason text) RETURNS jsonb
 LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$
DECLARE p record; old factory_packing_product_archives; versions jsonb; current_version bigint:=0; audit_id bigint;
BEGIN
 IF expected IS NULL OR expected<0 OR want IS NULL OR reason IS NULL OR length(trim(reason)) NOT BETWEEN 1 AND 1000 THEN
 RAISE EXCEPTION 'INVALID_REQUEST' USING ERRCODE='22023'; END IF;
 IF NOT EXISTS(SELECT 1 FROM users u JOIN shops x ON x.id=u.shop_id WHERE u.id=actor AND u.shop_id=s AND u.roles='ADMIN' AND x.business_type='FACTORY') THEN
 RAISE EXCEPTION 'FORBIDDEN' USING ERRCODE='42501'; END IF;
 PERFORM pg_advisory_xact_lock(s);
 SELECT * INTO p FROM factory_packing_stock_all WHERE shop_id=s AND sheet_id=(key->>'costingSheetId')::bigint AND item_id=(key->>'costingItemId')::bigint AND source_version=(key->>'sourceVersion')::bigint
 AND warehouse_id=(key->>'warehouseId')::bigint AND location_id=(key->>'locationId')::bigint AND batch=upper(trim(key->>'batch'));
 IF NOT FOUND THEN RAISE EXCEPTION 'RECORD_NOT_FOUND' USING ERRCODE='P0002'; END IF;
 PERFORM 1 FROM factory_finished_balances WHERE shop_id=s AND item_id=p.item_id AND source_version=p.source_version AND warehouse_id=p.warehouse_id AND location_id=p.location_id AND batch=p.batch FOR UPDATE;
 SELECT jsonb_agg(jsonb_build_object('id',id,'version',version) ORDER BY id) INTO versions FROM factory_productions
 WHERE shop_id=s AND item_id=p.item_id AND source_version=p.source_version AND warehouse_id=p.warehouse_id AND location_id=p.location_id AND normalized_batch=p.batch AND status='CONFIRMED';
 IF versions IS DISTINCT FROM (SELECT jsonb_agg(e ORDER BY (e->>'id')::bigint) FROM jsonb_array_elements(key->'productions') e) THEN
 RAISE EXCEPTION 'STALE_VERSION' USING ERRCODE='23514'; END IF;
 SELECT * INTO old FROM factory_packing_product_archives WHERE shop_id=s AND item_id=p.item_id AND source_version=p.source_version AND warehouse_id=p.warehouse_id AND location_id=p.location_id AND batch=p.batch FOR UPDATE;
 IF FOUND THEN current_version:=old.version; END IF;
 IF current_version<>expected THEN
  IF current_version=expected+1 AND old.archived=want AND old.actor_id=actor AND old.reason=trim(reason) THEN
   RETURN jsonb_build_object('archived',want,'archiveVersion',current_version,'identity',key); END IF;
  RAISE EXCEPTION 'STALE_VERSION' USING ERRCODE='23514'; END IF;
 IF current_version>0 AND old.archived=want THEN RETURN jsonb_build_object('archived',want,'archiveVersion',current_version,'identity',key); END IF;
 INSERT INTO factory_deletion_audit(shop_id,module,record_id,operation,actor_id,reason,snapshot)
 VALUES(s,'packing-products',p.item_id,CASE WHEN want THEN 'ARCHIVE' ELSE 'RESTORE' END,actor,trim(reason),jsonb_build_object('identity',key,'previous',to_jsonb(old))) RETURNING id INTO audit_id;
 INSERT INTO factory_packing_product_archives VALUES(s,p.item_id,p.source_version,p.warehouse_id,p.location_id,p.batch,want,current_version+1,actor,trim(reason),now())
 ON CONFLICT(shop_id,item_id,source_version,warehouse_id,location_id,batch) DO UPDATE SET archived=excluded.archived,version=excluded.version,actor_id=excluded.actor_id,reason=excluded.reason,updated_at=excluded.updated_at;
 INSERT INTO factory_stock_revisions(shop_id,version) VALUES(s,1) ON CONFLICT(shop_id) DO UPDATE SET version=factory_stock_revisions.version+1;
 INSERT INTO factory_stock_events(shop_id) VALUES(s);
 RETURN jsonb_build_object('archived',want,'archiveVersion',current_version+1,'identity',key,'auditId',audit_id);
END $$;
REVOKE ALL ON FUNCTION factory_archive_packing_product(bigint,bigint,jsonb,bigint,boolean,text) FROM PUBLIC;
CREATE FUNCTION factory_packing_archive_cleanup() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path FROM CURRENT AS $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM factory_productions p WHERE p.shop_id=OLD.shop_id AND p.item_id=OLD.item_id AND p.source_version=OLD.source_version AND p.warehouse_id=OLD.warehouse_id AND p.location_id=OLD.location_id AND p.normalized_batch=OLD.normalized_batch AND p.status='CONFIRMED') THEN
 DELETE FROM factory_packing_product_archives WHERE shop_id=OLD.shop_id AND item_id=OLD.item_id AND source_version=OLD.source_version AND warehouse_id=OLD.warehouse_id AND location_id=OLD.location_id AND batch=OLD.normalized_batch;
 END IF; RETURN OLD;
END $$;
CREATE TRIGGER factory_packing_archive_cleanup AFTER DELETE ON factory_productions FOR EACH ROW EXECUTE FUNCTION factory_packing_archive_cleanup();
DO $$ DECLARE f record; BEGIN
 FOR f IN SELECT p.oid::regprocedure signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname=current_schema()
 AND p.proname IN ('factory_archive_packing_product','factory_packing_archive_cleanup') LOOP
 EXECUTE format('ALTER FUNCTION %s SET search_path TO pg_catalog,%I,pg_temp',f.signature,current_schema()); END LOOP;
END $$;
-- Renaming preserves the original view ACL on the all-stock view. Copy SELECT
-- grants to the new active view so existing non-owner Packing clients retain access.
DO $$ DECLARE a record; grantee_sql text; BEGIN
 FOR a IN SELECT x.grantee FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
 CROSS JOIN LATERAL aclexplode(coalesce(c.relacl,acldefault('r',c.relowner))) x
 WHERE n.nspname=current_schema() AND c.relname='factory_packing_stock_all'
 AND x.privilege_type='SELECT' AND x.grantee<>c.relowner LOOP
  grantee_sql:=CASE WHEN a.grantee=0 THEN 'PUBLIC' ELSE quote_ident(pg_get_userbyid(a.grantee)) END;
  EXECUTE 'GRANT SELECT ON factory_packing_stock TO '||grantee_sql;
 END LOOP;
END $$;
