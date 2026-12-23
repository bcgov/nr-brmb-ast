package ca.bc.gov.srm.farm.crm.resource;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Explicit nulls clear the date and the Dataverse lookup in the same account PATCH. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CrmAccountOptOutResetResource extends CrmResource {
  @JsonProperty("vsi_quitagristabilityprogram")
  private final boolean optedOut = false;

  @JsonProperty("vsi_quitagristabilityprogramdate")
  private final String optOutDate = null;

  @JsonProperty("vsi_QuitAgristabilityProgramYearApplied")
  private final String optOutProgramYear = null;
}
