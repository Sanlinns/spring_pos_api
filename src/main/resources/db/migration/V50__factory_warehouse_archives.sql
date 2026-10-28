-- Visibility markers intentionally have no FK to costing items, stock, or documents.
-- Retain archives even when a balance becomes zero. No changes to stock/history.
CREATE TABLE IF NOT EXISTS factory_warehouse_archives (
 shop_id bigint NOT NULL,
 stock_kind varchar(20) NOT NULL CHECK(stock_kind IN ('BULK','FINISHED')),
 item_id bigint NOT NULL CHECK(item_id>0),
 source_version bigint NOT NULL CHECK(source_version>=0),
 warehouse_id bigint NOT NULL CHECK(warehouse_id>0),
 location_id bigint NOT NULL CHECK(location_id>0),
 batch varchar(100) NOT NULL CHECK(length(trim(batch))>0 AND batch=upper(trim(batch))),
 name varchar(200) NOT NULL CHECK(length(trim(name))>0),
 reason varchar(1000) NOT NULL CHECK(length(trim(reason))>0),
 archived_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(shop_id,stock_kind,item_id,source_version,warehouse_id,location_id,batch)
);
-- Also enforce the complete identity if a compatible legacy repeatable created the table.
CREATE UNIQUE INDEX IF NOT EXISTS factory_warehouse_archives_identity
 ON factory_warehouse_archives(shop_id,stock_kind,item_id,source_version,warehouse_id,location_id,batch);
