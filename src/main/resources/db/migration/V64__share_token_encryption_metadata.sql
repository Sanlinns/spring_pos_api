ALTER TABLE sheet.workbook_shares
 ADD COLUMN token_nonce VARCHAR(16),
 ADD COLUMN encryption_key_version VARCHAR(32);
-- Backfill metadata only from the existing V63 v1 envelope; no token decryption or rotation.
-- Twelve nonce bytes occupy the first sixteen Base64URL characters after "v1.".
UPDATE sheet.workbook_shares
 SET token_nonce=substring(encrypted_token from 4 for 16),encryption_key_version='v1'
 WHERE encrypted_token ~ '^v1\.[A-Za-z0-9_-]{95}$';
CREATE UNIQUE INDEX workbook_shares_encryption_nonce_idx
 ON sheet.workbook_shares(encryption_key_version,token_nonce)
 WHERE token_nonce IS NOT NULL AND encryption_key_version IS NOT NULL;
