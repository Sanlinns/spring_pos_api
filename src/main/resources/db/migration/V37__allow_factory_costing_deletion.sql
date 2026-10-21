-- V36 protects finalized records at database level as well as in the service.
-- Allow permanent deletion and the parent timestamp/version change caused by an
-- item deletion. Finalized business fields and all surviving items remain immutable.
CREATE OR REPLACE FUNCTION factory_costing_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 IF OLD.status='FINALIZED' AND
    (to_jsonb(NEW) - 'updated_at' - 'version') IS DISTINCT FROM
    (to_jsonb(OLD) - 'updated_at' - 'version')
 THEN RAISE EXCEPTION 'Finalized costing is read-only'; END IF;
 IF (NEW.shop_id,NEW.created_by_account_id,NEW.currency_code,NEW.created_at)
   IS DISTINCT FROM (OLD.shop_id,OLD.created_by_account_id,OLD.currency_code,OLD.created_at)
 THEN RAISE EXCEPTION 'Costing ownership and currency are immutable'; END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION factory_costing_item_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE sheet_status text; sheet_key bigint;
BEGIN
 IF TG_OP='DELETE' THEN sheet_key=OLD.costing_sheet_id; ELSE sheet_key=NEW.costing_sheet_id; END IF;
 SELECT status INTO sheet_status FROM factory_costing_sheets WHERE id=sheet_key FOR UPDATE;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 IF sheet_status='FINALIZED' THEN RAISE EXCEPTION 'Finalized costing items are read-only'; END IF;
 IF TG_OP='INSERT' AND (SELECT count(*) FROM factory_costing_items WHERE costing_sheet_id=sheet_key)>=100
 THEN RAISE EXCEPTION 'Maximum 100 items'; END IF;
 IF TG_OP='UPDATE' AND (NEW.costing_sheet_id,NEW.client_item_id) IS DISTINCT FROM (OLD.costing_sheet_id,OLD.client_item_id)
 THEN RAISE EXCEPTION 'Item identity is immutable'; END IF;
 RETURN NEW;
END $$;
