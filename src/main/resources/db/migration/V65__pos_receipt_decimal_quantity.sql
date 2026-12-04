-- Exact widening conversion; preserves historical quantities and all relationships.
ALTER TABLE IF EXISTS pos_receipt_items ALTER COLUMN qty TYPE NUMERIC(12,2) USING qty::NUMERIC(12,2);
