-- V30 already supplied region/city; preserve those columns and existing data.
ALTER TABLE login_sessions
    ADD COLUMN latitude DOUBLE PRECISION,
    ADD COLUMN longitude DOUBLE PRECISION,
    ADD COLUMN location_accuracy DOUBLE PRECISION,
    ADD COLUMN country VARCHAR(120),
    ADD COLUMN district VARCHAR(120),
    ADD COLUMN location_source VARCHAR(20),
    ADD COLUMN location_updated_at TIMESTAMPTZ,
    ADD COLUMN network_region VARCHAR(120),
    ADD COLUMN network_city VARCHAR(120),
    ADD CONSTRAINT login_session_location_source CHECK (location_source IN ('GPS', 'IP', 'NONE')),
    ADD CONSTRAINT login_session_latitude CHECK (latitude BETWEEN -90 AND 90),
    ADD CONSTRAINT login_session_longitude CHECK (longitude BETWEEN -180 AND 180),
    ADD CONSTRAINT login_session_accuracy CHECK (location_accuracy >= 0 AND location_accuracy < 'Infinity'::double precision);

UPDATE login_sessions SET network_region=region, network_city=city,
    location_source=CASE WHEN ip_address IS NOT NULL OR country_code IS NOT NULL OR region IS NOT NULL OR city IS NOT NULL THEN 'IP' ELSE 'NONE' END,
    location_updated_at=CASE WHEN ip_address IS NOT NULL OR country_code IS NOT NULL OR region IS NOT NULL OR city IS NOT NULL THEN last_seen_at ELSE NULL END;
