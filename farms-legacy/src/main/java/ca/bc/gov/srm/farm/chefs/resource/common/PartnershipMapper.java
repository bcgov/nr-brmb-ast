package ca.bc.gov.srm.farm.chefs.resource.common;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import ca.bc.gov.srm.farm.chefs.resource.statementA.StatementAPartner;
import ca.bc.gov.srm.farm.domain.Client;
import ca.bc.gov.srm.farm.domain.FarmingOperation;
import ca.bc.gov.srm.farm.domain.FarmingOperationPartner;
import ca.bc.gov.srm.farm.domain.Person;

/** Statement A and Interim report the applicant's share separately from the partner grid. */
public final class PartnershipMapper {

  private PartnershipMapper() {
  }

  @FunctionalInterface
  public interface ClientLookup {
    Client readClient(Integer pin) throws SQLException;
  }

  public static void applyOperationShare(FarmingOperation operation, String businessStructure, Double percentage) {
    if ("partnership".equals(businessStructure) && percentage != null && percentage > 0) {
      operation.setPartnershipPercent(percentage / 100.0);
    }
  }

  public static List<FarmingOperationPartner> mapPartners(List<StatementAPartner> grid, FarmingOperation operation,
      ClientLookup lookup) throws SQLException {
    List<FarmingOperationPartner> partners = new ArrayList<>();
    if (grid == null) {
      return partners;
    }

    for (StatementAPartner row : grid) {
      if (row == null || row.getPin() == null) {
        continue;
      }
      FarmingOperationPartner partner = new FarmingOperationPartner();
      partner.setFarmingOperation(operation);
      partner.setParticipantPin(row.getPin());
      Client client = lookup.readClient(row.getPin());
      if (client != null && client.getOwner() != null) {
        Person owner = client.getOwner();
        partner.setFirstName(owner.getFirstName());
        partner.setLastName(owner.getLastName());
        partner.setCorpName(owner.getCorpName());
      }
      Double percent = row.getPercent();
      partner.setPartnerPercent(percent != null && percent > 0 ? BigDecimal.valueOf(percent / 100.0) : BigDecimal.ZERO);
      partners.add(partner);
    }
    return partners;
  }
}
