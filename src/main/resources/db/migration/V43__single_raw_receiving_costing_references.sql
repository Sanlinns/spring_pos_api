-- Additive: V41 standalone receipts and V42 batch receipts keep their existing representation.
ALTER TABLE factory_raw_receivings ADD CONSTRAINT factory_raw_receiving_material_identity UNIQUE(shop_id,id,material_id);
CREATE TABLE factory_raw_receiving_costing_references (
 shop_id bigint NOT NULL, receiving_id bigint NOT NULL, material_id bigint NOT NULL,
 mapping_id bigint NOT NULL, source_version bigint NOT NULL CHECK(source_version>=0),
 snapshot jsonb NOT NULL CHECK(jsonb_typeof(snapshot)='object'),
 PRIMARY KEY(shop_id,receiving_id),
 FOREIGN KEY(shop_id,receiving_id,material_id) REFERENCES factory_raw_receivings(shop_id,id,material_id),
 FOREIGN KEY(shop_id,mapping_id,material_id) REFERENCES factory_raw_costing_mappings(shop_id,id,material_id)
);
CREATE FUNCTION factory_raw_receiving_reference_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE receipt_status text; batch_key bigint;
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'Raw costing references cannot be removed'; END IF;
 SELECT status,receiving_batch_id INTO receipt_status,batch_key FROM factory_raw_receivings
  WHERE shop_id=NEW.shop_id AND id=NEW.receiving_id FOR UPDATE;
 IF receipt_status IS DISTINCT FROM 'DRAFT' OR batch_key IS NOT NULL
 THEN RAISE EXCEPTION 'Raw costing reference requires a standalone draft; confirmed history is immutable'; END IF;
 IF TG_OP='UPDATE' AND (NEW.shop_id,NEW.receiving_id,NEW.material_id,NEW.mapping_id)
  IS DISTINCT FROM (OLD.shop_id,OLD.receiving_id,OLD.material_id,OLD.mapping_id)
 THEN RAISE EXCEPTION 'Raw costing reference identity is immutable'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER factory_raw_receiving_reference_guard BEFORE INSERT OR UPDATE OR DELETE
 ON factory_raw_receiving_costing_references FOR EACH ROW EXECUTE FUNCTION factory_raw_receiving_reference_guard();
