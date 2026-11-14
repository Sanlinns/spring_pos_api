-- Retry credentials are encrypted with the backend JWT secret, never stored in plaintext.
ALTER TABLE login_sessions ADD COLUMN retry_credential TEXT;
ALTER TABLE consumed_refresh_tokens ADD COLUMN request_hash VARCHAR(64);
