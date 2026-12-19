-- Dedicated biometric data; existing POS/authentication tables and policies are unchanged.
CREATE TABLE staff_face_profiles (
    id UUID PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE CASCADE,
    staff_id BIGINT NOT NULL UNIQUE REFERENCES staff(id) ON DELETE CASCADE,
    encrypted_embedding BYTEA NOT NULL CHECK (octet_length(encrypted_embedding) BETWEEN 29 AND 65536),
    encryption_key_version VARCHAR(64) NOT NULL,
    model_version VARCHAR(160) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    consent_at TIMESTAMPTZ NOT NULL,
    registered_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    registered_by BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    UNIQUE (shop_id, staff_id)
);

-- Enforce same-tenant writes without altering existing staff/users keys or tables.
CREATE FUNCTION enforce_staff_face_tenant() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    PERFORM 1 FROM staff WHERE id = NEW.staff_id AND shop_id = NEW.shop_id FOR KEY SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Invalid face tenant membership' USING ERRCODE = '23503'; END IF;
    IF TG_TABLE_NAME = 'staff_face_profiles' THEN
        PERFORM 1 FROM users WHERE id = NEW.registered_by AND shop_id = NEW.shop_id AND roles = 'ADMIN' FOR KEY SHARE;
        IF NOT FOUND THEN RAISE EXCEPTION 'Invalid face enrollment authority' USING ERRCODE = '23503'; END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER staff_face_profile_tenant BEFORE INSERT OR UPDATE ON staff_face_profiles
FOR EACH ROW EXECUTE FUNCTION enforce_staff_face_tenant();

CREATE TABLE staff_face_challenges (
    token_hash CHAR(64) PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE CASCADE,
    staff_id BIGINT NOT NULL REFERENCES staff(id) ON DELETE CASCADE,
    account_type VARCHAR(8) NOT NULL CHECK (account_type IN ('USER','STAFF')),
    account_id BIGINT NOT NULL,
    session_id UUID NOT NULL,
    purpose VARCHAR(8) NOT NULL CHECK (purpose IN ('ENROLL','VERIFY','RESULT')),
    profile_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    invalidated_at TIMESTAMPTZ,
    CHECK (expires_at > created_at)
);
CREATE INDEX idx_staff_face_challenge_subject ON staff_face_challenges(shop_id,staff_id);
CREATE INDEX idx_staff_face_challenge_expiry ON staff_face_challenges(expires_at);
CREATE TRIGGER staff_face_challenge_tenant BEFORE INSERT OR UPDATE ON staff_face_challenges
FOR EACH ROW EXECUTE FUNCTION enforce_staff_face_tenant();

CREATE TABLE staff_face_auth_logs (
    id UUID PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE CASCADE,
    staff_id BIGINT REFERENCES staff(id) ON DELETE SET NULL,
    event VARCHAR(32) NOT NULL,
    outcome VARCHAR(64) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX idx_staff_face_auth_logs_time ON staff_face_auth_logs(occurred_at);
CREATE INDEX idx_staff_face_auth_logs_subject ON staff_face_auth_logs(shop_id,staff_id);

-- Shared between application instances. No image, embedding, score, IP or token is audited.
CREATE TABLE staff_face_rate_limits (
    shop_id BIGINT NOT NULL REFERENCES shops(id) ON DELETE CASCADE,
    scope VARCHAR(80) NOT NULL,
    window_start TIMESTAMPTZ NOT NULL,
    attempts INTEGER NOT NULL CHECK (attempts > 0),
    PRIMARY KEY(shop_id,scope,window_start)
);
