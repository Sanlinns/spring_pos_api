-- V38 is immutable: preserve its applied checksum (-1055534761).
-- Widen the existing constraint without rounding or rewriting monetary values.
ALTER TABLE factory_receivings
 DROP CONSTRAINT factory_receivings_cost_per_unit_check,
 ADD CONSTRAINT factory_receivings_cost_per_unit_check
 CHECK(cost_per_unit>=0 AND cost_per_unit<1e30 AND scale(cost_per_unit)<=64);

CREATE INDEX factory_receiving_sheet_reference ON factory_receivings(sheet_id,item_id);
