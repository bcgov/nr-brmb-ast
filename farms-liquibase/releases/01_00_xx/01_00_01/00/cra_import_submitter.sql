--liquibase formatted sql
--changeset farms:widen-imported-by-user
ALTER TABLE farms.farm_import_versions
    ALTER COLUMN imported_by_user TYPE varchar(256);
