CREATE TABLE note_share_links (
    id UUID PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    account_type VARCHAR(20) NOT NULL CHECK (account_type IN ('USER','STAFF')),
    account_id BIGINT NOT NULL,
    link_name VARCHAR(160) NOT NULL CHECK (length(btrim(link_name))>0),
    token_hash VARCHAR(64) NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    allow_images BOOLEAN NOT NULL DEFAULT TRUE,
    max_images INTEGER NOT NULL DEFAULT 5 CHECK (max_images BETWEEN 1 AND 10),
    max_submissions INTEGER NOT NULL DEFAULT 100 CHECK (max_submissions BETWEEN 1 AND 10000),
    submission_count INTEGER NOT NULL DEFAULT 0 CHECK (submission_count>=0 AND submission_count<=max_submissions),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ
);
CREATE INDEX idx_note_shares_owner ON note_share_links(shop_id,account_type,account_id,created_at DESC,id DESC);
CREATE INDEX idx_note_shares_account_type ON note_share_links(account_type);
CREATE INDEX idx_note_shares_account_id ON note_share_links(account_id);
CREATE INDEX idx_note_shares_active ON note_share_links(active);
CREATE INDEX idx_note_shares_expires ON note_share_links(expires_at);
ALTER TABLE shop_account_notes
    ADD COLUMN source VARCHAR(30) DEFAULT 'PRIVATE' CHECK (source IN ('PRIVATE','PUBLIC_SHARE')),
    ADD COLUMN share_link_id UUID REFERENCES note_share_links(id) ON DELETE SET NULL,
    ADD COLUMN submitted_by VARCHAR(100),
    ADD COLUMN submitted_at TIMESTAMPTZ;
CREATE INDEX idx_notes_share_link ON shop_account_notes(share_link_id) WHERE share_link_id IS NOT NULL;
CREATE TABLE note_share_submissions (
    id UUID PRIMARY KEY,
    share_link_id UUID NOT NULL REFERENCES note_share_links(id) ON DELETE CASCADE,
    request_id UUID NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    submitted_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_note_share_submission_request UNIQUE(share_link_id,request_id)
);
CREATE TABLE note_share_rate_limits (
    bucket_key VARCHAR(64) PRIMARY KEY,
    window_start BIGINT NOT NULL,
    hit_count INTEGER NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_note_share_rate_expiry ON note_share_rate_limits(expires_at);
