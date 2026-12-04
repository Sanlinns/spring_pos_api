-- Nullable audit fields preserve legacy rows without inventing historical catalog prices/actors.
ALTER TABLE IF EXISTS pos_receipt_items
    ADD COLUMN original_unit_price NUMERIC(15,2),
    ADD COLUMN price_overridden BOOLEAN,
    ADD COLUMN price_override_user_id BIGINT,
    ADD COLUMN price_override_staff_id BIGINT,
    ADD COLUMN price_overridden_at TIMESTAMPTZ,
    ADD CONSTRAINT receipt_price_override_audit_check CHECK (
        (original_unit_price IS NULL AND price_overridden IS NULL
         AND price_override_user_id IS NULL AND price_override_staff_id IS NULL AND price_overridden_at IS NULL)
        OR (original_unit_price IS NOT NULL AND original_unit_price >= 0 AND
            ((price_overridden IS FALSE AND price = original_unit_price AND price_override_user_id IS NULL
              AND price_override_staff_id IS NULL AND price_overridden_at IS NULL)
             OR (price_overridden IS TRUE AND price > 0 AND price <> original_unit_price
                 AND price_overridden_at IS NOT NULL
                 AND ((price_override_user_id IS NOT NULL AND price_override_staff_id IS NULL)
                      OR (price_override_user_id IS NULL AND price_override_staff_id IS NOT NULL)))))
    );
