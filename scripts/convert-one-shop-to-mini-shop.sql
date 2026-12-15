-- OPTIONAL psql operator script, never a Flyway migration.
-- Default is a rollback-only rehearsal. Explicit -v apply=true commits.
-- Verify the target database and exact, case-sensitive shop_code first.
\set ON_ERROR_STOP on
\if :{?shop_code}
\else
\echo 'Required: psql ... -v shop_code=VERIFIED_CODE -f scripts/convert-one-shop-to-mini-shop.sql'
\quit 2
\endif
\if :{?apply}
\else
\set apply false
\endif
BEGIN;
SET LOCAL lock_timeout = '10s';
SELECT set_config('binhlaig.convert_shop_code', :'shop_code', true);
-- Block concurrent account creation/type edits until consistency is verified.
DO $$
DECLARE
 code text := current_setting('binhlaig.convert_shop_code');
 target_id bigint;
 previous_type text;
 expected_users integer;
 affected integer;
BEGIN
 IF code IS NULL OR btrim(code)='' THEN RAISE EXCEPTION 'A verified shop_code is required'; END IF;
 IF NOT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version='74' AND success) THEN
  RAISE EXCEPTION 'Apply Flyway V74 successfully before conversion';
 END IF;
 SELECT id INTO STRICT target_id FROM shops WHERE shop_code=code;
 PERFORM pg_advisory_xact_lock(target_id);
 LOCK TABLE shops, users IN SHARE ROW EXCLUSIVE MODE;
 SELECT id,business_type INTO STRICT target_id,previous_type FROM shops WHERE shop_code=code FOR UPDATE;
 IF previous_type <> 'SUPERMARKET' THEN RAISE EXCEPTION 'Target must currently be SUPERMARKET'; END IF;
 SELECT count(*) INTO expected_users FROM users WHERE shop_id=target_id;
 IF expected_users=0 THEN RAISE EXCEPTION 'Selected shop has no associated users'; END IF;
 IF EXISTS (SELECT 1 FROM users WHERE shop_id=target_id AND
       (business_type IS DISTINCT FROM 'SUPERMARKET' OR shop_code IS DISTINCT FROM code)) THEN
  RAISE EXCEPTION 'Associated user type/code mismatch; review before conversion';
 END IF;
 UPDATE shops SET business_type='MINI_SHOP',updated_at=now() WHERE id=target_id AND shop_code=code AND business_type='SUPERMARKET';
 GET DIAGNOSTICS affected=ROW_COUNT;
 IF affected<>1 THEN RAISE EXCEPTION 'Expected exactly one shop update'; END IF;
 UPDATE users SET business_type='MINI_SHOP' WHERE shop_id=target_id;
 GET DIAGNOSTICS affected=ROW_COUNT;
 IF affected<>expected_users THEN RAISE EXCEPTION 'Associated user count changed'; END IF;
 IF EXISTS (SELECT 1 FROM users WHERE shop_id=target_id AND business_type IS DISTINCT FROM 'MINI_SHOP') THEN
  RAISE EXCEPTION 'Account consistency verification failed';
 END IF;
END $$;
SELECT id,shop_code,business_type FROM shops WHERE shop_code=:'shop_code';
SELECT id,shop_id,shop_code,business_type FROM users WHERE shop_id=(SELECT id FROM shops WHERE shop_code=:'shop_code') ORDER BY id;
\if :apply
COMMIT;
\echo 'Selected shop conversion committed. Refresh or sign in again for current JWT claims.'
\else
ROLLBACK;
\echo 'Rehearsal rolled back. Review output; use -v apply=true only for an approved conversion.'
\endif
