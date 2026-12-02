-- AS-3861: configuration parameters for filing CHEFS Opt Out submissions.
-- Inserts missing rows only, so values already set in an environment are preserved.
-- In each environment, upload cdogs/templates/Opt_Out_Form_CDOGS_Template.docx to CDOGS
-- and set 'CDOGS - Opt Out - Template GUID' in the app.
INSERT INTO farms.farm_configuration_parameters
  (configuration_parameter_id, parameter_name, parameter_value, sensitive_data_ind,
   config_param_type_code, revision_count, who_created, when_created, who_updated, when_updated)
SELECT nextval('farms.farm_cp_seq'), s.parameter_name, s.parameter_value, 'N',
       'STRING', 1, 'AS-3861', statement_timestamp() AT TIME ZONE 'America/Vancouver',
       'AS-3861', statement_timestamp() AT TIME ZONE 'America/Vancouver'
FROM (VALUES
  ('CRM - Queues - Opt Out', '*. Opt Out'),
  ('CDOGS - Opt Out - Template GUID', 'placeholder')
) AS s(parameter_name, parameter_value)
WHERE NOT EXISTS (SELECT 1 FROM farms.farm_configuration_parameters p
                  WHERE p.parameter_name = s.parameter_name);
