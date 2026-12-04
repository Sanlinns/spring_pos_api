-- Retain all existing staff grants/revocations; typed IDs prevent USER/STAFF collisions.
ALTER TABLE pos_price_override_permissions
    ADD COLUMN user_id BIGINT,
    DROP CONSTRAINT pos_price_override_permissions_pkey,
    ALTER COLUMN staff_id DROP NOT NULL,
    ADD CONSTRAINT pos_price_override_staff_unique UNIQUE(shop_id,staff_id),
    ADD CONSTRAINT pos_price_override_user_unique UNIQUE(shop_id,user_id),
    ADD CONSTRAINT pos_price_override_account_check CHECK (
        (staff_id IS NOT NULL AND user_id IS NULL)
        OR (staff_id IS NULL AND user_id IS NOT NULL AND user_id > 0)
    );
