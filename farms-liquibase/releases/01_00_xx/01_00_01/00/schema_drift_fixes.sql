--liquibase formatted sql

--changeset awilkinson:drop-unused-farm-users-columns
-- Tables migrated from Oracle still have these columns. source_directory is NOT NULL there and
-- farms_user_pkg.create_user does not supply it, so new users cannot be inserted.
-- IF EXISTS: databases built from database/farms/tables never had them.
ALTER TABLE farms.farm_users
    DROP COLUMN IF EXISTS source_directory,
    DROP COLUMN IF EXISTS account_name;

--changeset awilkinson:add-farm-fmv-url-index
-- Declared in database/farms/tables/farm_fair_market_values.sql, but lost when release 01_00_00
-- rebuilt the table. IF NOT EXISTS: some databases still have it.
CREATE INDEX IF NOT EXISTS farm_fmv_farm_url_fk_i ON farms.farm_fair_market_values (url_id);
