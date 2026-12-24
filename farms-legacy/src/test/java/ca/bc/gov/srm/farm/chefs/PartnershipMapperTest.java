package ca.bc.gov.srm.farm.chefs;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import ca.bc.gov.srm.farm.chefs.resource.common.PartnershipMapper;
import ca.bc.gov.srm.farm.chefs.resource.statementA.StatementAPartner;
import ca.bc.gov.srm.farm.domain.Client;
import ca.bc.gov.srm.farm.domain.FarmingOperation;
import ca.bc.gov.srm.farm.domain.FarmingOperationPartner;
import ca.bc.gov.srm.farm.domain.Person;

class PartnershipMapperTest {

  @Test
  void onlyPositivePartnershipSharesOverrideTheDefault() {
    FarmingOperation operation = new FarmingOperation();
    operation.setPartnershipPercent(1.0);
    PartnershipMapper.applyOperationShare(operation, "soleProprietorship", 25.0);
    PartnershipMapper.applyOperationShare(operation, "partnership", null);
    PartnershipMapper.applyOperationShare(operation, "partnership", 0.0);
    assertEquals(1.0, operation.getPartnershipPercent());
    PartnershipMapper.applyOperationShare(operation, "partnership", 62.5);
    assertEquals(0.625, operation.getPartnershipPercent());
  }

  @Test
  void mapsClientNamesAndSharesOnlyForRowsWithPins() throws SQLException {
    FarmingOperation operation = new FarmingOperation();
    StatementAPartner row = new StatementAPartner();
    row.setPin(1234567);
    row.setPercent(37.5);
    Person owner = new Person();
    owner.setFirstName("Alex");
    owner.setLastName("Lee");
    owner.setCorpName("Test Farm");
    Client client = new Client();
    client.setOwner(owner);

    List<FarmingOperationPartner> partners = PartnershipMapper.mapPartners(
        Arrays.asList(new StatementAPartner(), row), operation, pin -> {
          assertEquals(row.getPin(), pin);
          return client;
        });

    assertEquals(1, partners.size());
    FarmingOperationPartner partner = partners.get(0);
    assertSame(operation, partner.getFarmingOperation());
    assertEquals(row.getPin(), partner.getParticipantPin());
    assertEquals("Alex", partner.getFirstName());
    assertEquals("Lee", partner.getLastName());
    assertEquals("Test Farm", partner.getCorpName());
    assertEquals(0.375, partner.getPartnerPercent().doubleValue());
  }

  @Test
  void handlesLegacySubmissionsAndUnknownClients() throws SQLException {
    FarmingOperation operation = new FarmingOperation();
    assertTrue(PartnershipMapper.mapPartners(null, operation, pin -> fail("Unexpected lookup")).isEmpty());
    StatementAPartner row = new StatementAPartner();
    row.setPin(1234567);
    FarmingOperationPartner partner = PartnershipMapper.mapPartners(Arrays.asList(row), operation, pin -> null).get(0);
    assertEquals(row.getPin(), partner.getParticipantPin());
    assertNull(partner.getCorpName());
    assertEquals(0.0, partner.getPartnerPercent().doubleValue());
  }
}
