-- Widen quantity columns only; retain integer capacity, IDs, ledger checks and monetary values.
ALTER TABLE products ALTER COLUMN product_quantity_amount TYPE numeric(13,3);
ALTER TABLE products ALTER COLUMN opening_balance TYPE numeric(20,3);
ALTER TABLE products ALTER COLUMN total_stock TYPE numeric(20,3);
ALTER TABLE products ALTER COLUMN sold_quantity TYPE numeric(20,3);
ALTER TABLE products ALTER COLUMN stock_correction TYPE numeric(20,3);
ALTER TABLE products ALTER COLUMN historical_sold_quantity TYPE numeric(20,3);
ALTER TABLE stock_movements ALTER COLUMN quantity_delta TYPE numeric(20,3);
ALTER TABLE stock_movements ALTER COLUMN balance_before TYPE numeric(20,3);
ALTER TABLE stock_movements ALTER COLUMN balance_after TYPE numeric(20,3);
ALTER TABLE pos_receipt_items ALTER COLUMN qty TYPE numeric(13,3);
ALTER TABLE pos_receipt_items ALTER COLUMN sale_quantity TYPE numeric(15,3);
ALTER TABLE purchase_items ALTER COLUMN purchase_quantity TYPE numeric(13,3);
ALTER TABLE purchase_items ALTER COLUMN stock_quantity TYPE numeric(13,3);
ALTER TABLE purchase_return_items ALTER COLUMN stock_quantity TYPE numeric(13,3);
ALTER TABLE purchase_cost_initializations ALTER COLUMN stock_quantity TYPE numeric(13,3);
ALTER TABLE products ADD COLUMN pyi_cup_enabled boolean NOT NULL DEFAULT false;
ALTER TABLE products ADD CONSTRAINT chk_pyi_cup_unit CHECK (NOT pyi_cup_enabled OR lower(trim(unit)) IN ('pyi', U&'\1015\103c\100a\103a'));
ALTER TABLE pos_receipt_items ADD COLUMN stock_unit varchar(30), ADD COLUMN sale_unit_label varchar(30), ADD COLUMN conversion_factor_snapshot numeric(24,8);
