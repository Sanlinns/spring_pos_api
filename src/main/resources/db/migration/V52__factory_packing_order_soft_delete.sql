-- Preserve identity, snapshots, idempotency and all existing history guards.
ALTER TABLE factory_orders ADD COLUMN deleted_at timestamptz, ADD COLUMN deleted_by bigint REFERENCES users(id),
 ADD CONSTRAINT factory_order_deleted_draft CHECK ((deleted_at IS NULL AND deleted_by IS NULL) OR (deleted_at IS NOT NULL AND deleted_by IS NOT NULL AND status='DRAFT'));
CREATE INDEX factory_order_live_history ON factory_orders(shop_id,created_at DESC,id) WHERE deleted_at IS NULL;
CREATE FUNCTION factory_order_has_references(s bigint,o uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM factory_order_reservations WHERE shop_id=s AND order_id=o)
 OR EXISTS(SELECT 1 FROM factory_dispatches WHERE shop_id=s AND order_id=o)
 OR EXISTS(SELECT 1 FROM factory_order_fulfillments WHERE shop_id=s AND order_id=o)
 OR EXISTS(SELECT 1 FROM factory_dispatch_movements WHERE shop_id=s AND order_id=o)
$$;
CREATE OR REPLACE FUNCTION factory_order_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='UPDATE' THEN
  IF OLD.deleted_at IS NOT NULL THEN RAISE EXCEPTION 'Deleted order history is immutable'; END IF;
  IF NEW.deleted_at IS NOT NULL THEN
   IF OLD.status<>'DRAFT' OR NEW.deleted_by IS NULL OR NEW.version<>OLD.version+1
    OR (to_jsonb(NEW)-'deleted_at'-'deleted_by'-'version'-'updated_at') IS DISTINCT FROM (to_jsonb(OLD)-'deleted_at'-'deleted_by'-'version'-'updated_at')
    OR factory_order_has_references(OLD.shop_id,OLD.id)
   THEN RAISE EXCEPTION 'Only unreferenced drafts may be deleted' USING ERRCODE='23514'; END IF;
  ELSIF NEW.deleted_by IS NOT NULL THEN RAISE EXCEPTION 'Deletion audit requires deletion'; END IF;
 END IF;
 IF TG_OP='DELETE' OR OLD.status='CANCELLED' THEN RAISE EXCEPTION 'Order history is immutable'; END IF;
 IF (NEW.id,NEW.shop_id,NEW.order_number,NEW.client_draft_id,NEW.import_payload,NEW.created_by,NEW.created_at)
 IS DISTINCT FROM (OLD.id,OLD.shop_id,OLD.order_number,OLD.client_draft_id,OLD.import_payload,OLD.created_by,OLD.created_at)
 THEN RAISE EXCEPTION 'Order identity is immutable'; END IF;
 IF OLD.status='CONFIRMED' AND (NEW.status<>'CANCELLED' OR NEW.document IS DISTINCT FROM OLD.document OR NEW.buyer_id<>OLD.buyer_id)
 THEN RAISE EXCEPTION 'Confirmed order snapshots are immutable'; END IF;
 IF NEW.status='CANCELLED' AND EXISTS(SELECT 1 FROM factory_dispatch_movements m WHERE m.shop_id=OLD.shop_id AND m.order_id=OLD.id)
 THEN RAISE EXCEPTION 'ORDER_ALREADY_DISPATCHED: whole-order cancellation after shipping is unsupported'; END IF;
 RETURN NEW;
END $$;


-- Lock the parent when references are added, including direct SQL writes.
CREATE FUNCTION factory_order_live_reference_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 PERFORM 1 FROM factory_orders WHERE shop_id=NEW.shop_id AND id=NEW.order_id AND deleted_at IS NULL FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'Live order required' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER factory_reservation_live_order BEFORE INSERT ON factory_order_reservations FOR EACH ROW EXECUTE FUNCTION factory_order_live_reference_guard();
CREATE TRIGGER factory_fulfillment_live_order BEFORE INSERT ON factory_order_fulfillments FOR EACH ROW EXECUTE FUNCTION factory_order_live_reference_guard();
CREATE TRIGGER factory_dispatch_live_order BEFORE INSERT ON factory_dispatches FOR EACH ROW EXECUTE FUNCTION factory_order_live_reference_guard();
