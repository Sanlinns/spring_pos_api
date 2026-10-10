ALTER TABLE shops ADD COLUMN timezone VARCHAR(64) NOT NULL DEFAULT 'Asia/Yangon';
ALTER TABLE shops ADD CONSTRAINT shops_timezone_supported CHECK (timezone IN ('Asia/Yangon', 'Asia/Tokyo'));

-- Additive only: historical timezone-less timestamps have unknown provenance.
ALTER TABLE pos_receipts ADD COLUMN created_at_utc TIMESTAMPTZ;
ALTER TABLE timecard_shifts ADD COLUMN clock_in_time_utc TIMESTAMPTZ;
ALTER TABLE timecard_shifts ADD COLUMN clock_out_time_utc TIMESTAMPTZ;
ALTER TABLE timecard_breaks ADD COLUMN start_time_utc TIMESTAMPTZ;
ALTER TABLE timecard_breaks ADD COLUMN end_time_utc TIMESTAMPTZ;
ALTER TABLE tasks ADD COLUMN created_at_utc TIMESTAMPTZ;
ALTER TABLE tasks ADD COLUMN updated_at_utc TIMESTAMPTZ;
ALTER TABLE shop_features ADD COLUMN created_at_utc TIMESTAMPTZ;
ALTER TABLE shop_features ADD COLUMN updated_at_utc TIMESTAMPTZ;
ALTER TABLE timecard_schedules ADD COLUMN created_at_utc TIMESTAMPTZ;
ALTER TABLE timecard_schedules ADD COLUMN updated_at_utc TIMESTAMPTZ;
ALTER TABLE receipt_settings ADD COLUMN created_at_utc TIMESTAMPTZ;
ALTER TABLE receipt_settings ADD COLUMN updated_at_utc TIMESTAMPTZ;
ALTER TABLE receipt_ads ADD COLUMN created_at_utc TIMESTAMPTZ;
ALTER TABLE receipt_ads ADD COLUMN updated_at_utc TIMESTAMPTZ;
