-- Independent opt-in; existing registrations and unrelated shop settings are preserved.
CREATE TABLE shop_face_settings (
    id UUID PRIMARY KEY,
    shop_id BIGINT NOT NULL UNIQUE REFERENCES shops(id) ON DELETE CASCADE,
    face_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0)
);

CREATE FUNCTION enforce_shop_face_settings_owner() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.updated_by IS NOT NULL THEN
        PERFORM 1 FROM users WHERE id=NEW.updated_by AND shop_id=NEW.shop_id AND roles='ADMIN' FOR KEY SHARE;
        IF NOT FOUND THEN RAISE EXCEPTION 'Invalid face settings authority' USING ERRCODE='23503'; END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER shop_face_settings_owner BEFORE INSERT OR UPDATE ON shop_face_settings
FOR EACH ROW EXECUTE FUNCTION enforce_shop_face_settings_owner();

CREATE INDEX idx_staff_face_profiles_active_shop_updated ON staff_face_profiles(shop_id,updated_at)
WHERE active=true;
