-- Additive audit data; receipts, items and checkout request identities are retained.
ALTER TABLE pos_receipts
    ADD COLUMN voided_at timestamptz,
    ADD COLUMN voided_by_user_id bigint,
    ADD COLUMN voided_by_staff_id bigint,
    ADD COLUMN void_reason varchar(500),
    ADD CONSTRAINT chk_receipt_void_audit CHECK (
        (voided_at IS NULL AND voided_by_user_id IS NULL AND voided_by_staff_id IS NULL)
        OR (status = 'VOIDED' AND voided_at IS NOT NULL
            AND num_nonnulls(voided_by_user_id, voided_by_staff_id) = 1));

-- PostgreSQL generated names are discovered by their definitions rather than assumed.
DO $$ DECLARE c record; BEGIN
    FOR c IN SELECT conname FROM pg_constraint
        WHERE conrelid = 'stock_movements'::regclass AND contype = 'c'
          AND pg_get_constraintdef(oid) LIKE '%operation%'
    LOOP
        EXECUTE format('ALTER TABLE stock_movements DROP CONSTRAINT %I', c.conname);
    END LOOP;
END $$;
ALTER TABLE stock_movements
    ADD CONSTRAINT chk_stock_movement_operation CHECK (
        operation IN ('OPENING_BALANCE','ADD_STOCK','STOCK_CORRECTION','SALE','SALE_REVERSAL')),
    ADD CONSTRAINT chk_stock_movement_direction CHECK (
        (operation = 'SALE' AND quantity_delta < 0)
        OR (operation IN ('ADD_STOCK','SALE_REVERSAL') AND quantity_delta > 0)
        OR (operation = 'OPENING_BALANCE' AND quantity_delta >= 0)
        OR operation = 'STOCK_CORRECTION');
