-- Preserve original documents, payment records and historical cost snapshots.
ALTER TABLE purchases
    ADD COLUMN returned_amount numeric(15,2) NOT NULL DEFAULT 0 CHECK(returned_amount>=0 AND returned_amount<=grand_total),
    ADD COLUMN refunded_amount numeric(15,2) NOT NULL DEFAULT 0 CHECK(refunded_amount>=0 AND refunded_amount<=paid_amount),
    ADD COLUMN refund_due_amount numeric(15,2) GENERATED ALWAYS AS
        (greatest(paid_amount-refunded_amount-(grand_total-returned_amount),0)) STORED;

-- V70 used unnamed checks; discover their names rather than assume generated suffixes.
DO $$ DECLARE constraint_row record; BEGIN
    FOR constraint_row IN SELECT conname FROM pg_constraint
        WHERE conrelid='purchases'::regclass AND contype='c'
          AND (pg_get_constraintdef(oid) LIKE '%outstanding_amount%'
               OR pg_get_constraintdef(oid) LIKE '%payment_status%')
    LOOP EXECUTE format('ALTER TABLE purchases DROP CONSTRAINT %I',constraint_row.conname); END LOOP;
END $$;
ALTER TABLE purchases
    ADD CONSTRAINT chk_purchase_net_outstanding CHECK(outstanding_amount=greatest(grand_total-returned_amount-paid_amount+refunded_amount,0)),
    ADD CONSTRAINT chk_purchase_payment_status CHECK(payment_status IN ('UNPAID','PARTIAL','PAID')),
    ADD CONSTRAINT chk_purchase_net_payment_status CHECK(
        (payment_status='PAID' AND paid_amount-refunded_amount>=grand_total-returned_amount)
        OR (payment_status='UNPAID' AND paid_amount-refunded_amount=0 AND grand_total-returned_amount>0)
        OR (payment_status='PARTIAL' AND paid_amount-refunded_amount>0 AND paid_amount-refunded_amount<grand_total-returned_amount));

ALTER TABLE purchase_items ADD CONSTRAINT uq_purchase_item_document UNIQUE(shop_id,purchase_id,id);
CREATE TABLE purchase_returns (
    id bigserial PRIMARY KEY, shop_id bigint NOT NULL REFERENCES shops(id), purchase_id bigint NOT NULL,
    kind varchar(16) NOT NULL CHECK(kind IN ('RETURN','REVERSAL')), return_date date NOT NULL,
    reason varchar(500) NOT NULL CHECK(btrim(reason)<>''),
    supplier_credit_amount numeric(15,2) NOT NULL CHECK(supplier_credit_amount>=0),
    purchase_value numeric(15,2) NOT NULL CHECK(purchase_value>=supplier_credit_amount),
    inventory_value numeric(38,8) NOT NULL CHECK(inventory_value>=0),
    cost_variance numeric(38,8) GENERATED ALWAYS AS (inventory_value-supplier_credit_amount) STORED,
    request_id uuid NOT NULL, created_by bigint NOT NULL REFERENCES users(id), created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(shop_id,id), UNIQUE(shop_id,purchase_id,id), UNIQUE(shop_id,kind,request_id),
    FOREIGN KEY(shop_id,purchase_id) REFERENCES purchases(shop_id,id)
);
CREATE TABLE purchase_return_items (
    id bigserial PRIMARY KEY, shop_id bigint NOT NULL, purchase_id bigint NOT NULL, return_id bigint NOT NULL,
    purchase_item_id bigint NOT NULL, product_id bigint NOT NULL, stock_unit varchar(30) NOT NULL,
    stock_quantity numeric(12,2) NOT NULL CHECK(stock_quantity>0),
    purchase_value numeric(15,2) NOT NULL CHECK(purchase_value>=0),
    inventory_unit_cost numeric(24,8) NOT NULL CHECK(inventory_unit_cost>=0),
    inventory_value numeric(38,8) NOT NULL CHECK(inventory_value>=0),
    UNIQUE(return_id,purchase_item_id),
    FOREIGN KEY(shop_id,purchase_id,return_id) REFERENCES purchase_returns(shop_id,purchase_id,id),
    FOREIGN KEY(shop_id,purchase_id,purchase_item_id) REFERENCES purchase_items(shop_id,purchase_id,id),
    FOREIGN KEY(shop_id,product_id) REFERENCES products(shop_id,id)
);
CREATE INDEX idx_purchase_return_items_source ON purchase_return_items(shop_id,purchase_item_id);
CREATE INDEX idx_purchase_returns_date ON purchase_returns(shop_id,return_date);
CREATE TABLE purchase_refunds (
    id bigserial PRIMARY KEY, shop_id bigint NOT NULL, purchase_id bigint NOT NULL,
    amount numeric(15,2) NOT NULL CHECK(amount>0), refund_date date NOT NULL,
    payment_method varchar(24) NOT NULL CHECK(payment_method IN ('CASH','MOBILE_PAY','BANK_TRANSFER')),
    payment_reference varchar(160), reason varchar(500) NOT NULL CHECK(btrim(reason)<>''),
    request_id uuid NOT NULL, created_by bigint NOT NULL REFERENCES users(id), created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(shop_id,request_id), FOREIGN KEY(shop_id,purchase_id) REFERENCES purchases(shop_id,id)
);
CREATE INDEX idx_purchase_refunds_date ON purchase_refunds(shop_id,refund_date);

ALTER TABLE stock_movements
    ADD COLUMN purchase_return_id bigint,
    ADD CONSTRAINT fk_stock_purchase_return FOREIGN KEY(shop_id,purchase_id,purchase_return_id) REFERENCES purchase_returns(shop_id,purchase_id,id);
ALTER TABLE stock_movements DROP CONSTRAINT chk_stock_movement_operation, DROP CONSTRAINT chk_stock_movement_direction;
ALTER TABLE stock_movements
    ADD CONSTRAINT chk_stock_movement_operation CHECK(operation IN ('OPENING_BALANCE','ADD_STOCK','STOCK_CORRECTION','SALE','SALE_REVERSAL','PURCHASE_IN','PURCHASE_RETURN')),
    ADD CONSTRAINT chk_stock_movement_direction CHECK((operation IN ('SALE','PURCHASE_RETURN') AND quantity_delta<0)
        OR (operation IN ('ADD_STOCK','SALE_REVERSAL','PURCHASE_IN') AND quantity_delta>0)
        OR (operation='OPENING_BALANCE' AND quantity_delta>=0) OR operation='STOCK_CORRECTION'),
    ADD CONSTRAINT chk_purchase_return_movement CHECK(operation<>'PURCHASE_RETURN' OR
        (shop_id IS NOT NULL AND purchase_id IS NOT NULL AND purchase_return_id IS NOT NULL AND unit_cost IS NOT NULL AND unit_cost>=0
         AND created_by IS NOT NULL AND request_id IS NOT NULL AND reason IS NOT NULL));
