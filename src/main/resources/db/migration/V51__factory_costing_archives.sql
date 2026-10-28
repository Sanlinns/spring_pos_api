-- Additive archive metadata; existing references, snapshots and images remain untouched.
ALTER TABLE factory_costing_sheets
 ADD COLUMN archived boolean NOT NULL DEFAULT false,
 ADD COLUMN archived_at timestamptz,
 ADD COLUMN archived_by_account_id bigint REFERENCES users(id),
 ADD CONSTRAINT factory_sheet_archive_metadata CHECK
  ((NOT archived AND archived_at IS NULL AND archived_by_account_id IS NULL)
    OR (archived AND archived_at IS NOT NULL AND archived_by_account_id IS NOT NULL));
ALTER TABLE factory_costing_items
 ADD COLUMN archived boolean NOT NULL DEFAULT false,
 ADD COLUMN archived_at timestamptz,
 ADD COLUMN archived_by_account_id bigint REFERENCES users(id),
 ADD CONSTRAINT factory_item_archive_metadata CHECK
  ((NOT archived AND archived_at IS NULL AND archived_by_account_id IS NULL)
    OR (archived AND archived_at IS NOT NULL AND archived_by_account_id IS NOT NULL));
CREATE INDEX factory_costing_active_shop_updated ON factory_costing_sheets(shop_id,updated_at DESC,id DESC) WHERE NOT archived;

CREATE OR REPLACE FUNCTION factory_costing_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 -- Only archive metadata, timestamp and optimistic version can change on a finalized sheet.
 IF (OLD.status='FINALIZED' OR OLD.archived) AND
    (to_jsonb(NEW)-'updated_at'-'version'-'archived'-'archived_at'-'archived_by_account_id') IS DISTINCT FROM
    (to_jsonb(OLD)-'updated_at'-'version'-'archived'-'archived_at'-'archived_by_account_id')
 THEN RAISE EXCEPTION 'Finalized or archived costing is read-only'; END IF;
 IF OLD.archived AND (NEW.archived,NEW.archived_at,NEW.archived_by_account_id)
    IS DISTINCT FROM (OLD.archived,OLD.archived_at,OLD.archived_by_account_id)
 THEN RAISE EXCEPTION 'Archive metadata is immutable'; END IF;
 IF (NEW.shop_id,NEW.created_by_account_id,NEW.currency_code,NEW.created_at)
    IS DISTINCT FROM (OLD.shop_id,OLD.created_by_account_id,OLD.currency_code,OLD.created_at)
 THEN RAISE EXCEPTION 'Costing ownership and currency are immutable'; END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION factory_costing_item_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE sheet_status text; sheet_key bigint; sheet_archived boolean;
BEGIN
 IF TG_OP='DELETE' THEN sheet_key=OLD.costing_sheet_id; ELSE sheet_key=NEW.costing_sheet_id; END IF;
 SELECT status,archived INTO sheet_status,sheet_archived FROM factory_costing_sheets WHERE id=sheet_key FOR UPDATE;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 IF TG_OP='INSERT' THEN
  IF sheet_status='FINALIZED' OR sheet_archived THEN RAISE EXCEPTION 'Finalized or archived costing items are read-only'; END IF;
  IF (SELECT count(*) FROM factory_costing_items WHERE costing_sheet_id=sheet_key)>=100 THEN RAISE EXCEPTION 'Maximum 100 items'; END IF;
 ELSE
  -- Explicit metadata-only archiving is permitted; snapshots and business fields stay immutable.
  IF (sheet_status='FINALIZED' OR sheet_archived OR OLD.archived) AND
     (NEW.id,NEW.costing_sheet_id,NEW.client_item_id,NEW.display_order,NEW.inputs,NEW.snapshot,
      NEW.original_image_storage_key,NEW.packaged_image_storage_key,NEW.original_metadata,NEW.packaged_metadata)
     IS DISTINCT FROM
     (OLD.id,OLD.costing_sheet_id,OLD.client_item_id,OLD.display_order,OLD.inputs,OLD.snapshot,
      OLD.original_image_storage_key,OLD.packaged_image_storage_key,OLD.original_metadata,OLD.packaged_metadata)
  THEN RAISE EXCEPTION 'Finalized or archived costing items are read-only'; END IF;
  IF OLD.archived AND (NEW.archived,NEW.archived_at,NEW.archived_by_account_id)
     IS DISTINCT FROM (OLD.archived,OLD.archived_at,OLD.archived_by_account_id)
  THEN RAISE EXCEPTION 'Archive metadata is immutable'; END IF;
  IF (NEW.costing_sheet_id,NEW.client_item_id) IS DISTINCT FROM (OLD.costing_sheet_id,OLD.client_item_id)
  THEN RAISE EXCEPTION 'Item identity is immutable'; END IF;
 END IF;
 RETURN NEW;
END $$;

-- A receipt's frozen source version remains valid across archive-only revisions,
-- without accepting unrelated edits/deletions. No FK: audit rows must not obstruct
-- the existing physical deletion of an otherwise unreferenced archived sheet.
CREATE TABLE factory_costing_archive_versions (
 shop_id bigint NOT NULL,
 sheet_id bigint NOT NULL,
 version bigint NOT NULL CHECK(version>=0),
 PRIMARY KEY(shop_id,sheet_id,version)
);
