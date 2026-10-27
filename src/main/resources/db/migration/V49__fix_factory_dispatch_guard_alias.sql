-- Keep V48 and its checksum intact. Only the confirmation query alias changes:
-- record variable o must not collide with a SQL table alias of the same name.
CREATE OR REPLACE FUNCTION factory_dispatch_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE o factory_orders; BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'Dispatch history cannot be deleted'; END IF;
 IF TG_OP='INSERT' THEN
  SELECT * INTO o FROM factory_orders WHERE shop_id=NEW.shop_id AND id=NEW.order_id FOR UPDATE;
  IF o.status IS DISTINCT FROM 'CONFIRMED' OR NEW.status<>'DRAFT' OR NEW.order_version<>o.version
   OR NEW.order_snapshot IS DISTINCT FROM ((o.document-'lines')||jsonb_build_object('id',o.id,'orderNumber',o.order_number))
  THEN RAISE EXCEPTION 'Dispatch requires matching confirmed order snapshot'; END IF;
 ELSE
  IF OLD.status<>'DRAFT' THEN RAISE EXCEPTION 'Confirmed/cancelled Dispatch history is immutable'; END IF;
  IF (NEW.id,NEW.shop_id,NEW.order_id,NEW.dispatch_number,NEW.order_snapshot,NEW.order_version,NEW.client_draft_id,NEW.import_payload,NEW.created_by,NEW.created_at)
   IS DISTINCT FROM (OLD.id,OLD.shop_id,OLD.order_id,OLD.dispatch_number,OLD.order_snapshot,OLD.order_version,OLD.client_draft_id,OLD.import_payload,OLD.created_by,OLD.created_at)
  THEN RAISE EXCEPTION 'Dispatch identity/snapshots are immutable'; END IF;
  IF NEW.status='CONFIRMED' THEN
   IF (to_jsonb(NEW)-'status'-'version'-'updated_at'-'updated_by'-'confirmed_at'-'confirmed_by')
    IS DISTINCT FROM (to_jsonb(OLD)-'status'-'version'-'updated_at'-'updated_by'-'confirmed_at'-'confirmed_by')
    OR NOT EXISTS(SELECT 1 FROM factory_orders fo WHERE fo.shop_id=NEW.shop_id AND fo.id=NEW.order_id AND fo.status='CONFIRMED' AND fo.version=NEW.order_version)
    OR NOT EXISTS(SELECT 1 FROM factory_dispatch_lines l WHERE l.shop_id=NEW.shop_id AND l.dispatch_id=NEW.id)
    OR EXISTS(SELECT 1 FROM factory_dispatch_lines l LEFT JOIN factory_dispatch_movements m
     ON m.shop_id=l.shop_id AND m.dispatch_id=l.dispatch_id AND m.item_id=l.item_id AND m.source_version=l.source_version
     AND m.warehouse_id=l.warehouse_id AND m.location_id=l.location_id AND m.batch=l.batch AND m.quantity=l.quantity
     WHERE l.shop_id=NEW.shop_id AND l.dispatch_id=NEW.id AND m.id IS NULL)
   THEN RAISE EXCEPTION 'Every Dispatch line requires matching immutable consumption'; END IF;
   UPDATE factory_order_fulfillments SET revision=revision+1 WHERE shop_id=NEW.shop_id AND order_id=NEW.order_id AND revision=NEW.fulfillment_revision;
   IF NOT FOUND THEN RAISE EXCEPTION 'Stale fulfillment revision'; END IF;
  END IF;
 END IF; RETURN NEW;
END $$;
