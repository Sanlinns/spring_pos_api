CREATE TABLE sheet.workbook_shares (
 id UUID PRIMARY KEY,
 workbook_id UUID NOT NULL REFERENCES sheet.workbooks(id) ON DELETE CASCADE,
 token_hash VARCHAR(64) NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
 permission VARCHAR(4) NOT NULL CHECK (permission IN ('VIEW','EDIT')),
 enabled BOOLEAN NOT NULL DEFAULT TRUE,
 expires_at TIMESTAMPTZ,
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 last_accessed_at TIMESTAMPTZ,
 revoked_at TIMESTAMPTZ,
 CHECK (revoked_at IS NULL OR enabled = FALSE)
);
CREATE INDEX workbook_shares_workbook_idx ON sheet.workbook_shares(workbook_id);
-- The unique constraint supplies the token_hash lookup index.
CREATE INDEX workbook_shares_active_idx ON sheet.workbook_shares(workbook_id,expires_at)
 WHERE enabled AND revoked_at IS NULL;
CREATE TABLE sheet.workbook_edit_history (
 id UUID PRIMARY KEY,
 workbook_id UUID NOT NULL REFERENCES sheet.workbooks(id) ON DELETE CASCADE,
 previous_revision BIGINT NOT NULL,
 new_revision BIGINT NOT NULL,
 previous_data JSONB NOT NULL,
 actor_type VARCHAR(5) NOT NULL CHECK (actor_type IN ('OWNER','GUEST')),
 share_id UUID REFERENCES sheet.workbook_shares(id) ON DELETE SET NULL,
 updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(workbook_id,new_revision)
);
CREATE INDEX workbook_edit_history_retention_idx ON sheet.workbook_edit_history(updated_at);
-- Snapshot every versioned update (including metadata and identical data saves) atomically.
CREATE FUNCTION sheet.record_workbook_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.deleted_at IS NOT NULL AND OLD.deleted_at IS NULL THEN
  UPDATE sheet.workbook_shares SET enabled=FALSE,revoked_at=COALESCE(revoked_at,CURRENT_TIMESTAMP),updated_at=CURRENT_TIMESTAMP WHERE workbook_id=NEW.id;
 END IF;
 IF NEW.revision <> OLD.revision THEN
  INSERT INTO sheet.workbook_edit_history(id,workbook_id,previous_revision,new_revision,previous_data,actor_type)
  VALUES(gen_random_uuid(),NEW.id,OLD.revision,NEW.revision,OLD.data,'OWNER');
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER workbook_share_trash AFTER UPDATE ON sheet.workbooks
 FOR EACH ROW EXECUTE FUNCTION sheet.record_workbook_revision();
