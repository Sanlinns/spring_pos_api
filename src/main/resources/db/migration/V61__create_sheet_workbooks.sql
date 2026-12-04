CREATE SCHEMA IF NOT EXISTS sheet;
CREATE TABLE sheet.workbooks (
 id UUID PRIMARY KEY,
 owner_id VARCHAR(255) NOT NULL,
 name VARCHAR(255) NOT NULL CHECK (length(trim(name)) > 0),
 data JSONB NOT NULL CHECK (jsonb_typeof(data) = 'object'),
 starred BOOLEAN NOT NULL DEFAULT FALSE,
 revision BIGINT NOT NULL DEFAULT 0,
 created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
 last_opened_at TIMESTAMPTZ,
 deleted_at TIMESTAMPTZ
);
CREATE INDEX workbooks_owner_updated_idx ON sheet.workbooks(owner_id, updated_at DESC) WHERE deleted_at IS NULL;
CREATE INDEX workbooks_owner_starred_idx ON sheet.workbooks(owner_id, updated_at DESC) WHERE starred AND deleted_at IS NULL;
CREATE INDEX workbooks_owner_deleted_idx ON sheet.workbooks(owner_id, deleted_at DESC) WHERE deleted_at IS NOT NULL;
CREATE INDEX workbooks_owner_recent_idx ON sheet.workbooks(owner_id, last_opened_at DESC NULLS LAST) WHERE deleted_at IS NULL;
