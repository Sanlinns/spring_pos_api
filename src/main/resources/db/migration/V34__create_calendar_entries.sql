CREATE TABLE calendar_entries (
    id BIGSERIAL PRIMARY KEY,
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    creator_account_type VARCHAR(10) NOT NULL CHECK (creator_account_type = 'USER'),
    creator_account_id BIGINT NOT NULL REFERENCES users(id),
    title VARCHAR(200) NOT NULL CHECK (length(btrim(title)) > 0),
    note VARCHAR(10000),
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('NOTE','DELIVERY','SHIFT','MAINTENANCE','PROMOTION','PAYMENT')),
    priority VARCHAR(10) NOT NULL CHECK (priority IN ('NORMAL','HIGH')),
    entry_date DATE NOT NULL,
    end_date DATE NOT NULL,
    entry_time TIME(0),
    end_time TIME(0),
    assignee VARCHAR(200),
    completed BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT calendar_dates CHECK (end_date >= entry_date),
    CONSTRAINT calendar_times CHECK (
        (end_time IS NULL OR entry_time IS NOT NULL)
        AND (end_time IS NULL OR (end_date + end_time) > (entry_date + entry_time))),
    CONSTRAINT calendar_minute_times CHECK (
        (entry_time IS NULL OR extract(second FROM entry_time) = 0)
        AND (end_time IS NULL OR extract(second FROM end_time) = 0))
);
CREATE INDEX idx_calendar_shop_start ON calendar_entries (shop_id, entry_date, entry_time, id);
CREATE INDEX idx_calendar_shop_end ON calendar_entries (shop_id, end_date);

-- Creator identity is historical and cannot be reassigned by any update.
CREATE FUNCTION prevent_calendar_identity_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.shop_id, NEW.creator_account_type, NEW.creator_account_id, NEW.created_at)
       IS DISTINCT FROM ROW(OLD.shop_id, OLD.creator_account_type, OLD.creator_account_id, OLD.created_at) THEN
        RAISE EXCEPTION 'Calendar identity and creation timestamp are immutable';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER calendar_identity_immutable BEFORE UPDATE ON calendar_entries
    FOR EACH ROW EXECUTE FUNCTION prevent_calendar_identity_change();
