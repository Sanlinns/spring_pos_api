-- Nullable for existing hash-only links; hashes are irreversible and cannot be backfilled.
-- AES-256-GCM envelope v1: fresh nonce + ciphertext + authentication tag, never plaintext.
ALTER TABLE sheet.workbook_shares ADD COLUMN encrypted_token VARCHAR(256);
