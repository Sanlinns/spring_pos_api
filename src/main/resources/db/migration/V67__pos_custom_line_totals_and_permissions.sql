-- Additive snapshots; historical amounts and relationships are unchanged.
ALTER TABLE IF EXISTS pos_receipt_items
    ADD COLUMN custom_line_total NUMERIC(15,2),
    ADD COLUMN normal_line_total NUMERIC(15,2),
    ADD COLUMN effective_unit_price NUMERIC(30,12),
    ADD COLUMN price_difference NUMERIC(15,2),
    ADD COLUMN sale_unit VARCHAR(30),
    ADD COLUMN sale_quantity NUMERIC(14,2),
    DROP CONSTRAINT receipt_price_override_audit_check,
    ADD CONSTRAINT receipt_price_override_audit_check CHECK (
        (original_unit_price IS NULL AND price_overridden IS NULL
         AND price_override_user_id IS NULL AND price_override_staff_id IS NULL AND price_overridden_at IS NULL
         AND custom_line_total IS NULL)
        OR (original_unit_price IS NOT NULL AND original_unit_price >= 0 AND
            ((price_overridden IS FALSE AND ((custom_line_total IS NULL AND price = original_unit_price)
              OR (custom_line_total IS NOT NULL AND custom_line_total = round(original_unit_price * qty * (1 - discount_percent / 100), 2)))
              AND price_override_user_id IS NULL AND price_override_staff_id IS NULL AND price_overridden_at IS NULL)
             OR (price_overridden IS TRUE AND (custom_line_total IS NOT NULL OR (price > 0 AND price <> original_unit_price))
                 AND price_overridden_at IS NOT NULL
                 AND ((price_override_user_id IS NOT NULL AND price_override_staff_id IS NULL)
                      OR (price_override_user_id IS NULL AND price_override_staff_id IS NOT NULL)))))
    ),
    ADD CONSTRAINT receipt_custom_total_check CHECK (custom_line_total IS NULL OR
        (custom_line_total > 0 AND custom_line_total = line_total AND normal_line_total IS NOT NULL
         AND effective_unit_price IS NOT NULL AND effective_unit_price > 0 AND price_difference IS NOT NULL)),
    ADD CONSTRAINT receipt_price_difference_check CHECK (price_difference IS NULL OR
        (normal_line_total IS NOT NULL AND price_difference = line_total - normal_line_total)),
    ADD CONSTRAINT receipt_sale_quantity_check CHECK (
        (sale_unit IS NULL AND sale_quantity IS NULL) OR (sale_unit IS NOT NULL AND sale_quantity IS NOT NULL AND sale_quantity > 0));

-- Explicit deny rows override deployment bootstrap allowlists. Account IDs are retained for audit.
CREATE TABLE pos_price_override_permissions (
    shop_id BIGINT NOT NULL REFERENCES shops(id),
    staff_id BIGINT NOT NULL CHECK(staff_id > 0),
    allowed BOOLEAN NOT NULL,
    granted_by_user_id BIGINT NOT NULL CHECK(granted_by_user_id > 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (shop_id, staff_id)
);
