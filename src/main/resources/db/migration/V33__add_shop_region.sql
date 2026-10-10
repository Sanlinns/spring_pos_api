ALTER TABLE shops
    ADD COLUMN region VARCHAR(32) NOT NULL DEFAULT 'MYANMAR';

-- Timezone already exists from V32. Initialize all existing shops as requested;
-- country is not inferred from addresses or the previous timezone setting.
UPDATE shops SET timezone = 'Asia/Yangon' WHERE timezone <> 'Asia/Yangon';
