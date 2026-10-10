ALTER TABLE login_sessions
    ADD COLUMN ip_address VARCHAR(45),
    ADD COLUMN country_code VARCHAR(10),
    ADD COLUMN region VARCHAR(120),
    ADD COLUMN city VARCHAR(120),
    ADD COLUMN user_agent VARCHAR(512);
-- Existing shop/device and account indexes already serve listing and revocation.
