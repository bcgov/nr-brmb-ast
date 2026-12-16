/**
 * Copyright (c) 2026,
 * Government of British Columbia,
 * Canada
 *
 * All rights reserved.
 * This information contained herein may not be used in whole or in part
 * without the express written consent of the Government of British
 * Columbia, Canada.
 */
package ca.bc.gov.srm.farm.crm.resource;

import java.time.LocalDate;
import java.time.ZoneId;

import com.fasterxml.jackson.annotation.JsonProperty;

import ca.bc.gov.srm.farm.crm.CrmConstants;
import ca.bc.gov.srm.farm.crm.CrmTransferFormatUtil;

/** Account fields used by the CORE Account Opt Out flow. */
public class CrmAccountOptOutUpdateResource extends CrmResource {
  static final ZoneId OPT_OUT_DATE_ZONE = ZoneId.of("America/Vancouver");

  @JsonProperty("vsi_quitagristabilityprogram")
  private final boolean optOut = true;

  @JsonProperty("vsi_quitagristabilityprogramdate")
  private final String optOutDate;

  @JsonProperty("vsi_QuitAgristabilityProgramYearApplied@odata.bind")
  private final String optOutProgramYear;

  public CrmAccountOptOutUpdateResource(LocalDate optOutDate, String programYearId) {
    // Dataverse stores this date-only display field with User Local behavior.
    this.optOutDate = optOutDate.atStartOfDay(OPT_OUT_DATE_ZONE).toInstant().toString();
    this.optOutProgramYear = CrmTransferFormatUtil.formatNavigationPropertyValue(CrmConstants.PROGRAM_YEAR_ENDPOINT, programYearId);
  }
}
