CREATE TABLE factory_cash_entries (
    shop_id bigint NOT NULL REFERENCES shops(id),
    id uuid NOT NULL,
    business_date date NOT NULL,
    kind text NOT NULL CHECK (kind IN ('OPENING','RECEIPT','PAYMENT','TRANSFER','OWNER_DRAW')),
    from_account text CHECK (from_account IN ('DRAWER','SAFE','BANK')),
    to_account text CHECK (to_account IN ('DRAWER','SAFE','BANK')),
    source_id text,
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    amount numeric NOT NULL CHECK (amount > 0 AND amount < 1e24 AND scale(amount) <= 6),
    note varchar(250) NOT NULL,
    created_by bigint NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (shop_id,id),
    CHECK (CASE kind
        WHEN 'OPENING' THEN from_account IS NULL AND to_account IS NOT NULL AND source_id IS NULL
        WHEN 'RECEIPT' THEN from_account IS NULL AND to_account IS NOT NULL AND source_id IS NOT NULL
        WHEN 'PAYMENT' THEN from_account IS NOT NULL AND to_account IS NULL AND source_id IS NOT NULL
        WHEN 'TRANSFER' THEN from_account IS NOT NULL AND to_account IS NOT NULL AND from_account <> to_account AND source_id IS NULL
        WHEN 'OWNER_DRAW' THEN from_account IS NOT NULL AND to_account IS NULL AND source_id IS NULL
    END)
);
CREATE INDEX factory_cash_by_date ON factory_cash_entries(shop_id,business_date,created_at);
CREATE INDEX factory_cash_by_source ON factory_cash_entries(shop_id,kind,source_id);
CREATE UNIQUE INDEX factory_cash_opening_once ON factory_cash_entries(shop_id,currency,to_account) WHERE kind='OPENING';
CREATE TRIGGER factory_cash_entries_immutable BEFORE UPDATE OR DELETE ON factory_cash_entries
    FOR EACH ROW EXECUTE FUNCTION factory_finance_immutable();

CREATE VIEW factory_cash_movements AS
SELECT shop_id,business_date,currency,to_account AS account,amount FROM factory_cash_entries WHERE to_account IS NOT NULL
UNION ALL
SELECT shop_id,business_date,currency,from_account AS account,-amount FROM factory_cash_entries WHERE from_account IS NOT NULL;

CREATE TABLE factory_cash_close_balances (
    shop_id bigint NOT NULL, close_id uuid NOT NULL, currency text NOT NULL, account text NOT NULL,
    opening numeric NOT NULL, closing numeric NOT NULL,
    PRIMARY KEY(shop_id,close_id,currency,account),
    FOREIGN KEY(shop_id,close_id) REFERENCES factory_finance_closes(shop_id,id)
);
CREATE TRIGGER factory_cash_close_balances_immutable BEFORE UPDATE OR DELETE ON factory_cash_close_balances
    FOR EACH ROW EXECUTE FUNCTION factory_finance_immutable();

CREATE FUNCTION factory_cash_snapshot_on_close() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO factory_cash_close_balances(shop_id,close_id,currency,account,opening,closing)
    SELECT NEW.shop_id, NEW.id, currency, account,
           COALESCE(sum(amount) FILTER (WHERE business_date < NEW.period_start),0), sum(amount)
    FROM factory_cash_movements
    WHERE shop_id=NEW.shop_id AND business_date<=NEW.period_start
    GROUP BY currency,account;
    RETURN NEW;
END $$;

CREATE TRIGGER factory_cash_snapshot_after_close AFTER INSERT ON factory_finance_closes
    FOR EACH ROW EXECUTE FUNCTION factory_cash_snapshot_on_close();
