CREATE TABLE shop_account_notes (
 id UUID PRIMARY KEY,
 shop_id BIGINT NOT NULL REFERENCES shops(id),
 account_type VARCHAR(20) NOT NULL CHECK (account_type IN ('USER','STAFF')),
 account_id BIGINT NOT NULL,
 title VARCHAR(160) NOT NULL CHECK (length(btrim(title)) > 0),
 content TEXT NOT NULL DEFAULT '' CHECK (char_length(content) <= 100000),
 revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
 created_at TIMESTAMPTZ NOT NULL,
 updated_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_shop_account_notes_owner_updated ON shop_account_notes(shop_id,account_type,account_id,updated_at DESC,id DESC);
CREATE INDEX idx_shop_account_notes_account_type ON shop_account_notes(account_type);
CREATE INDEX idx_shop_account_notes_account_id ON shop_account_notes(account_id);
CREATE INDEX idx_shop_account_notes_updated ON shop_account_notes(updated_at DESC);
