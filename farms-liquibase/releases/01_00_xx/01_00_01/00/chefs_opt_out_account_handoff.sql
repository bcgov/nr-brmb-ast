--liquibase formatted sql

--changeset farms:track-chefs-opt-out-account-handoff
ALTER TABLE farms.farm_chef_submssn_crm_entities
    ADD COLUMN IF NOT EXISTS opt_out_account_handoff varchar(12)
    CHECK (opt_out_account_handoff IN ('PENDING', 'ACKNOWLEDGED'));

COMMENT ON COLUMN farms.farm_chef_submssn_crm_entities.opt_out_account_handoff IS
    'Account PATCH state for a CHEFS Opt Out enrolment reservation. PENDING requires reconciliation before retry.';
