-- shops.business_type is unconstrained varchar(50) and already accepts MINI_SHOP.
-- Only widen the existing users allowlist; preserve defaults and all stored rows.
ALTER TABLE users DROP CONSTRAINT users_business_type_check;
ALTER TABLE users ADD CONSTRAINT users_business_type_check
 CHECK (business_type IN ('SUPERMARKET','RESTAURANT','FASHION','FRUIT','BOTH','FACTORY','MINI_SHOP'));
