-- Additive only. Unknown historical costs deliberately remain NULL.
ALTER TABLE products ADD COLUMN average_inventory_cost numeric(24,8)
    CHECK (average_inventory_cost >= 0);
ALTER TABLE products ADD CONSTRAINT uq_purchase_product_shop UNIQUE(shop_id,id);
ALTER TABLE pos_receipt_items
    ADD COLUMN unit_cost_at_sale numeric(24,8),
    ADD COLUMN cost_of_goods_sold numeric(38,8),
    ADD COLUMN gross_profit numeric(38,8);

CREATE TABLE suppliers (
    id bigserial PRIMARY KEY, shop_id bigint NOT NULL REFERENCES shops(id),
    supplier_code varchar(64) NOT NULL, name varchar(255) NOT NULL CHECK (btrim(name) <> ''),
    contact_name varchar(255), phone varchar(64), email varchar(255), address varchar(1000), note varchar(2000),
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE','INACTIVE')),
    created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(shop_id,supplier_code), UNIQUE(shop_id,id)
);
CREATE INDEX idx_suppliers_shop_status ON suppliers(shop_id,status,id);
CREATE TABLE purchase_number_sequences (
    shop_id bigint NOT NULL REFERENCES shops(id), purchase_date date NOT NULL,
    last_number bigint NOT NULL CHECK(last_number > 0), PRIMARY KEY(shop_id,purchase_date)
);
CREATE TABLE purchases (
    id bigserial PRIMARY KEY, shop_id bigint NOT NULL REFERENCES shops(id), supplier_id bigint,
    supplier_name_snapshot varchar(255), purchase_no varchar(64) NOT NULL, invoice_no varchar(100),
    purchase_date date NOT NULL, currency varchar(3) NOT NULL CHECK(currency IN ('MMK','JPY')),
    subtotal numeric(15,2) NOT NULL CHECK(subtotal>=0), discount_amount numeric(15,2) NOT NULL CHECK(discount_amount>=0 AND discount_amount<=subtotal),
    transport_cost numeric(15,2) NOT NULL CHECK(transport_cost>=0), other_cost numeric(15,2) NOT NULL CHECK(other_cost>=0),
    grand_total numeric(15,2) NOT NULL CHECK(grand_total>=0 AND grand_total=subtotal-discount_amount+transport_cost+other_cost),
    paid_amount numeric(15,2) NOT NULL DEFAULT 0 CHECK(paid_amount>=0 AND paid_amount<=grand_total),
    outstanding_amount numeric(15,2) NOT NULL CHECK(outstanding_amount=grand_total-paid_amount),
    status varchar(32) NOT NULL CHECK(status IN ('DRAFT','CONFIRMED','CANCELLED','PARTIALLY_RETURNED','RETURNED')),
    payment_status varchar(16) NOT NULL CHECK(payment_status IN ('UNPAID','PARTIAL','PAID')),
    note varchar(2000), request_id uuid NOT NULL, created_by bigint NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
    confirmed_by bigint REFERENCES users(id), confirmed_at timestamptz,
    cancelled_by bigint REFERENCES users(id), cancelled_at timestamptz, cancellation_reason varchar(500),
    version bigint NOT NULL DEFAULT 0,
    UNIQUE(shop_id,id), UNIQUE(shop_id,purchase_no), UNIQUE(shop_id,request_id),
    FOREIGN KEY(shop_id,supplier_id) REFERENCES suppliers(shop_id,id),
    CHECK((status IN ('DRAFT','CANCELLED') AND confirmed_at IS NULL) OR (status IN ('CONFIRMED','PARTIALLY_RETURNED','RETURNED') AND confirmed_at IS NOT NULL)),
    CHECK(status<>'DRAFT' OR paid_amount=0),
    CHECK((payment_status='PAID' AND paid_amount=grand_total)
        OR (payment_status='UNPAID' AND paid_amount=0 AND grand_total>0)
        OR (payment_status='PARTIAL' AND paid_amount>0 AND paid_amount<grand_total))
);
CREATE INDEX idx_purchases_shop_date ON purchases(shop_id,purchase_date,id);
CREATE INDEX idx_purchases_shop_status ON purchases(shop_id,status,payment_status);
CREATE INDEX idx_purchases_supplier ON purchases(shop_id,supplier_id,purchase_date);
CREATE TABLE purchase_items (
    id bigserial PRIMARY KEY, shop_id bigint NOT NULL REFERENCES shops(id), purchase_id bigint NOT NULL,
    product_id bigint NOT NULL REFERENCES products(id), line_number integer NOT NULL,
    product_name_snapshot varchar(255) NOT NULL, sku_snapshot varchar(64), barcode_snapshot varchar(64),
    stock_unit varchar(30) NOT NULL, purchase_unit varchar(30) NOT NULL,
    purchase_quantity numeric(12,2) NOT NULL CHECK(purchase_quantity>0),
    stock_quantity numeric(12,2) NOT NULL CHECK(stock_quantity>0),
    conversion_factor numeric(24,8) NOT NULL CHECK(conversion_factor>0),
    calculation_mode varchar(16) NOT NULL CHECK(calculation_mode IN ('UNIT_COST','TOTAL_PRICE')),
    unit_cost numeric(24,8) NOT NULL CHECK(unit_cost>=0), line_subtotal numeric(15,2) NOT NULL CHECK(line_subtotal>=0),
    allocated_discount numeric(15,2) NOT NULL CHECK(allocated_discount>=0),
    allocated_transport_cost numeric(15,2) NOT NULL CHECK(allocated_transport_cost>=0),
    allocated_other_cost numeric(15,2) NOT NULL CHECK(allocated_other_cost>=0),
    landed_cost numeric(15,2) NOT NULL CHECK(landed_cost>=0 AND landed_cost=line_subtotal-allocated_discount+allocated_transport_cost+allocated_other_cost),
    landed_unit_cost numeric(24,8) NOT NULL CHECK(landed_unit_cost>=0),
    created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(purchase_id,line_number),
    FOREIGN KEY(shop_id,purchase_id) REFERENCES purchases(shop_id,id),
    FOREIGN KEY(shop_id,product_id) REFERENCES products(shop_id,id),
    CHECK(stock_quantity=purchase_quantity*conversion_factor)
);
CREATE INDEX idx_purchase_items_product ON purchase_items(shop_id,product_id,purchase_id);
CREATE TABLE purchase_payments (
    id bigserial PRIMARY KEY, shop_id bigint NOT NULL REFERENCES shops(id), purchase_id bigint NOT NULL,
    amount numeric(15,2) NOT NULL CHECK(amount>0),
    payment_method varchar(20) NOT NULL CHECK(payment_method IN ('CASH','MOBILE_PAY','BANK_TRANSFER')),
    payment_reference varchar(160), payment_date date NOT NULL, note varchar(2000), request_id uuid NOT NULL,
    created_by bigint NOT NULL REFERENCES users(id), created_at timestamptz NOT NULL DEFAULT now(),
    operation varchar(16) NOT NULL CHECK(operation IN ('CONFIRM','PAYMENT')),
    FOREIGN KEY(shop_id,purchase_id) REFERENCES purchases(shop_id,id), UNIQUE(shop_id,operation,request_id)
);
CREATE INDEX idx_purchase_payments_date ON purchase_payments(shop_id,payment_date,purchase_id);
CREATE TABLE purchase_unit_conversions (
    shop_id bigint NOT NULL REFERENCES shops(id), product_id bigint NOT NULL REFERENCES products(id),
    purchase_unit varchar(30) NOT NULL, stock_unit varchar(30) NOT NULL,
    factor numeric(24,8) NOT NULL CHECK(factor>0), created_by bigint NOT NULL REFERENCES users(id),
    updated_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(shop_id,product_id,purchase_unit),
    FOREIGN KEY(shop_id,product_id) REFERENCES products(shop_id,id)
);
CREATE TABLE purchase_cost_initializations (
    id bigserial PRIMARY KEY, shop_id bigint NOT NULL REFERENCES shops(id), product_id bigint NOT NULL REFERENCES products(id),
    stock_quantity numeric(12,2) NOT NULL CHECK(stock_quantity>=0), average_cost numeric(24,8) NOT NULL CHECK(average_cost>=0),
    reason varchar(500) NOT NULL, created_by bigint NOT NULL REFERENCES users(id),
    request_id uuid NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(shop_id,request_id),
    FOREIGN KEY(shop_id,product_id) REFERENCES products(shop_id,id)
);
ALTER TABLE stock_movements
    ADD COLUMN shop_id bigint REFERENCES shops(id), ADD COLUMN purchase_id bigint,
    ADD COLUMN unit_cost numeric(24,8), ADD COLUMN created_by bigint REFERENCES users(id), ADD COLUMN request_id uuid,
    ADD CONSTRAINT fk_stock_movement_purchase FOREIGN KEY(shop_id,purchase_id) REFERENCES purchases(shop_id,id),
    ADD CONSTRAINT fk_stock_movement_product_shop FOREIGN KEY(shop_id,product_id) REFERENCES products(shop_id,id),
    ADD CONSTRAINT chk_purchase_movement_audit CHECK(operation<>'PURCHASE_IN' OR
        (shop_id IS NOT NULL AND purchase_id IS NOT NULL AND unit_cost IS NOT NULL AND unit_cost>=0 AND created_by IS NOT NULL AND request_id IS NOT NULL));
ALTER TABLE stock_movements DROP CONSTRAINT chk_stock_movement_operation, DROP CONSTRAINT chk_stock_movement_direction;
ALTER TABLE stock_movements
    ADD CONSTRAINT chk_stock_movement_operation CHECK(operation IN ('OPENING_BALANCE','ADD_STOCK','STOCK_CORRECTION','SALE','SALE_REVERSAL','PURCHASE_IN')),
    ADD CONSTRAINT chk_stock_movement_direction CHECK((operation='SALE' AND quantity_delta<0)
        OR (operation IN ('ADD_STOCK','SALE_REVERSAL','PURCHASE_IN') AND quantity_delta>0)
        OR (operation='OPENING_BALANCE' AND quantity_delta>=0) OR operation='STOCK_CORRECTION');
CREATE INDEX idx_stock_purchase ON stock_movements(shop_id,purchase_id);
