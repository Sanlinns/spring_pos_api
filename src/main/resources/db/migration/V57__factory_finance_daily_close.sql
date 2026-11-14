CREATE TABLE factory_finance_closes (
 id uuid PRIMARY KEY,
 shop_id bigint NOT NULL REFERENCES shops(id),
 period_type text NOT NULL CHECK (period_type='DAY'),
 period_start date NOT NULL,
 timezone text NOT NULL,
 closed_by bigint NOT NULL REFERENCES users(id),
 closed_at timestamptz NOT NULL DEFAULT now(),
 formula text NOT NULL CHECK (formula='(income + expense) * rate'),
 rate numeric NOT NULL CHECK (rate=0.15),
 preview_token text NOT NULL,
 empty_day boolean NOT NULL,
 UNIQUE(shop_id,period_type,period_start), UNIQUE(shop_id,id)
);
CREATE TABLE factory_finance_totals (
 shop_id bigint NOT NULL, close_id uuid NOT NULL,
 currency text NOT NULL CHECK(currency ~ '^[A-Z]{3}$'),
 income numeric NOT NULL CHECK(income>=0), expense numeric NOT NULL CHECK(expense>=0),
 estimated_profit numeric NOT NULL CHECK(estimated_profit=(income+expense)*0.15),
 PRIMARY KEY(shop_id,close_id,currency),
 FOREIGN KEY(shop_id,close_id) REFERENCES factory_finance_closes(shop_id,id)
);
-- No foreign key to mutable source records: retain evidence even after source deletion.
CREATE TABLE factory_finance_sources (
 shop_id bigint NOT NULL, close_id uuid NOT NULL,
 source_type text NOT NULL CHECK(source_type IN ('ORDER','RECEIVING')),
 source_id text NOT NULL, source_date date NOT NULL,
 currency text NOT NULL CHECK(currency ~ '^[A-Z]{3}$'), amount numeric NOT NULL CHECK(amount>=0),
 PRIMARY KEY(shop_id,source_type,source_id),
 FOREIGN KEY(shop_id,close_id) REFERENCES factory_finance_closes(shop_id,id)
);
CREATE INDEX factory_finance_sources_close ON factory_finance_sources(shop_id,close_id);
CREATE FUNCTION factory_finance_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Closed finance snapshots are immutable'; END $$;
CREATE TRIGGER factory_finance_closes_immutable BEFORE UPDATE OR DELETE ON factory_finance_closes FOR EACH ROW EXECUTE FUNCTION factory_finance_immutable();
CREATE TRIGGER factory_finance_totals_immutable BEFORE UPDATE OR DELETE ON factory_finance_totals FOR EACH ROW EXECUTE FUNCTION factory_finance_immutable();
CREATE TRIGGER factory_finance_sources_immutable BEFORE UPDATE OR DELETE ON factory_finance_sources FOR EACH ROW EXECUTE FUNCTION factory_finance_immutable();
