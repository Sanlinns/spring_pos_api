-- Owner tuple also prevents mismatched attachment metadata at the database boundary.
ALTER TABLE shop_account_notes ADD CONSTRAINT uq_notes_owner_identity UNIQUE(id, shop_id, account_type, account_id);
CREATE TABLE note_attachments (
    id UUID PRIMARY KEY,
    note_id UUID NOT NULL,
    shop_id BIGINT NOT NULL,
    account_type VARCHAR(20) NOT NULL CHECK (account_type IN ('USER', 'STAFF')),
    account_id BIGINT NOT NULL,
    original_filename VARCHAR(255),
    storage_key VARCHAR(500) NOT NULL UNIQUE,
    content_type VARCHAR(100) NOT NULL CHECK (content_type IN ('image/jpeg', 'image/png', 'image/webp')),
    file_size BIGINT NOT NULL CHECK (file_size > 0 AND file_size <= 10485760),
    width INTEGER CHECK (width > 0),
    height INTEGER CHECK (height > 0),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_note_attachment_owner FOREIGN KEY(note_id, shop_id, account_type, account_id)
        REFERENCES shop_account_notes(id, shop_id, account_type, account_id) ON DELETE CASCADE
);
CREATE INDEX idx_note_attachments_owner ON note_attachments(note_id, shop_id, account_type, account_id, created_at, id);
CREATE INDEX idx_note_attachments_created ON note_attachments(created_at);
-- Durable filesystem deletion outbox: survives crashes and does not depend on the deleted note.
CREATE TABLE note_image_deletions (
    storage_key VARCHAR(500) PRIMARY KEY,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_note_image_deletions_created ON note_image_deletions(created_at);
