ALTER TABLE shops DROP CONSTRAINT shops_timezone_supported;
ALTER TABLE shops ADD CONSTRAINT shops_timezone_supported CHECK (timezone IN ('Asia/Yangon','Asia/Tokyo','Asia/Bangkok'));
