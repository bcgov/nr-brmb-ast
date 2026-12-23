package ca.bc.gov.srm.farm.chefs;

import static org.junit.jupiter.api.Assertions.*;
import static ca.bc.gov.srm.farm.chefs.database.ChefsSubmissionStatusCodes.*;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ca.bc.gov.srm.farm.chefs.database.ChefsFormTypeCodes;
import ca.bc.gov.srm.farm.chefs.processor.NppSubmissionProcessor;
import ca.bc.gov.srm.farm.chefs.processor.OptOutSubmissionProcessor;
import ca.bc.gov.srm.farm.chefs.processor.OptOutSubmissionValidator;
import ca.bc.gov.srm.farm.chefs.resource.npp.NppSubmissionDataResource;
import ca.bc.gov.srm.farm.chefs.resource.optOut.OptOutSubmissionDataResource;
import ca.bc.gov.srm.farm.chefs.resource.submission.*;
import ca.bc.gov.srm.farm.configuration.ConfigurationKeys;
import ca.bc.gov.srm.farm.configuration.ConfigurationUtility;
import ca.bc.gov.srm.farm.crm.CrmRestApiDao;
import ca.bc.gov.srm.farm.crm.resource.*;
import ca.bc.gov.srm.farm.dao.ChefsDatabaseDAO;
import ca.bc.gov.srm.farm.dao.OptOutSubmissionDAO;
import ca.bc.gov.srm.farm.dao.OptOutSubmissionDAO.AccountHandoff;
import ca.bc.gov.srm.farm.domain.Client;
import ca.bc.gov.srm.farm.domain.chefs.ChefsSubmission;
import ca.bc.gov.srm.farm.domain.codes.ParticipantClassCodes;
import ca.bc.gov.srm.farm.exception.ServiceException;

/** Local tests only: no Oracle, CHEFS or CORE connections or credentials. */
public class OptOutSubmissionTest {
  private static final String ENROLMENT_ID = "11111111-1111-4111-8111-111111111111";
  private static final Map<Field, Object> ORIGINALS = new HashMap<>();
  private static boolean optOutEnabled = true;

  @BeforeAll
  static void configureLocally() throws Exception {
    ConfigurationUtility configuration = new ConfigurationUtility() {
      @Override public void initialize(Object resource) { }
      @Override public boolean getBoolean(String key) { return !ConfigurationKeys.CHEFS_OPT_OUT_ENABLED.equals(key) || optOutEnabled; }
      @Override public String getValue(String key) {
        if (key == null) return null;
        if (ConfigurationKeys.ENVIRONMENT_NAME.equals(key)) return "DEV";
        if (ConfigurationKeys.CHEFS_UI_URL.equals(key)) return "https://chefs.example.com/";
        return key.contains("GUID") ? "11111111-1111-4111-8111-111111111111" : key;
      }
    };
    replace(ConfigurationUtility.class, "instance", configuration);
    replace(ChefsConfigurationUtil.class, "configUtil", configuration);
  }

  private static void replace(Class<?> type, String name, Object value) throws Exception {
    Field field = type.getDeclaredField(name);
    field.setAccessible(true);
    ORIGINALS.put(field, field.get(null));
    field.set(null, value);
  }

  @AfterAll
  static void restoreConfiguration() throws Exception {
    for (Map.Entry<Field, Object> entry : ORIGINALS.entrySet()) entry.getKey().set(null, entry.getValue());
  }

  private static OptOutSubmissionDataResource validData() throws Exception {
    return new ObjectMapper().readValue("{\"participantName\":\"SAMPLE Farmer\",\"agriStabilityAgriInvestPin\":12345678,"
        + "\"farmType\":{\"label\":\"Individual\",\"value\":\"individual\"},\"sinNumber\":\"123456789\","
        + "\"provinceTerritoryOfMainFarmstead\":\"BC\",\"reasonForCancelling\":\"noLongerFarming\","
        + "\"iWouldLikeToOptOutOfAgriStabilityForFollowingProgramYear\":\"2027\","
        + "\"authorizationSignature\":\"data:image/png;base64,SAMPLE\",\"signatureFullName\":\"SAMPLE Farmer\","
        + "\"authorizationSignatureDate\":\"2026-10-29T00:00:00-07:00\"}", OptOutSubmissionDataResource.class);
  }

  private static Client client() {
    Client client = new Client();
    client.setParticipantPin(12345678);
    client.setSin("123456789");
    client.setBusinessNumber("123456789RC0001");
    client.setTrustNumber("T12345678");
    return client;
  }

  private static <T extends ChefsSubmissionDataResource> SubmissionParentResource<T> submission(String guid, T data) {
    SubmissionResource<T> submission = new SubmissionResource<>();
    submission.setData(data);
    SubmissionParentResource<T> metadata = new SubmissionParentResource<>();
    metadata.setSubmissionGuid(guid);
    metadata.setDraft(false);
    metadata.setCreatedAt(Date.from(Instant.parse("2026-12-04T03:00:00Z")));
    metadata.setSubmission(submission);
    return metadata;
  }

  @Test void mapsTheExactSchemaKeysAndPreservesUploadedEvidence() throws Exception {
    OptOutSubmissionDataResource data = validData();
    assertEquals(2027, data.getYear());
    assertEquals(12345678, data.getParticipantPin());
    data.setSimplefile(new ObjectMapper().readTree("[{\"name\":\"certificate.pdf\",\"url\":\"SAMPLE\"}]"));
    JsonNode output = new ObjectMapper().valueToTree(data);
    assertEquals("2027", output.path("iWouldLikeToOptOutOfAgriStabilityForFollowingProgramYear").asText());
    assertEquals("certificate.pdf", output.path("simplefile").get(0).path("name").asText());
    assertFalse(output.has("year"));
    assertTrue(OptOutSubmissionValidator.validate(data, client()).isEmpty());
  }

  @Test void requiresOneAllowedYearAndRejectsMissingOrMalformedYears() throws Exception {
    for (String year : new String[] { null, "", "2026,2027", "2027.0", "2025", "99999999999999999" }) {
      OptOutSubmissionDataResource data = validData();
      data.setIWouldLikeToOptOutOfAgriStabilityForFollowingProgramYear(year);
      assertFalse(OptOutSubmissionValidator.validate(data, client()).isEmpty(), "year=" + year);
    }
  }

  @Test void acceptsBothYearsFromTheForm() throws Exception {
    for (String year : new String[] { "2026", "2027" }) {
      OptOutSubmissionDataResource data = validData();
      data.setIWouldLikeToOptOutOfAgriStabilityForFollowingProgramYear(year);
      assertTrue(OptOutSubmissionValidator.validate(data, client()).isEmpty());
    }
  }

  @Test void doesNotTruncateFractionalOrOversizedPinsToAnotherParticipant() throws Exception {
    for (String pin : new String[] { "12345678.5", "99999999999999999" }) {
      OptOutSubmissionDataResource data = new ObjectMapper().readValue(
          "{\"agriStabilityAgriInvestPin\":" + pin + "}", OptOutSubmissionDataResource.class);
      assertNull(data.getParticipantPin());
    }
  }

  @Test void validatesIndividualsAndStatusIndianSin() throws Exception {
    for (String type : new String[] { "individual", "statusIndianFarmingOnAReserve" }) {
      OptOutSubmissionDataResource data = validData();
      data.setFarmType(new LabelValue(type, type));
      data.setSinNumber("123 456 789");
      assertTrue(OptOutSubmissionValidator.validate(data, client()).isEmpty());
      data.setSinNumber("987654321");
      assertFalse(OptOutSubmissionValidator.validate(data, client()).isEmpty());
      data.setSinNumber("T123456789");
      assertFalse(OptOutSubmissionValidator.validate(data, client()).isEmpty());
    }
  }

  @Test void validatesCorporationAndCooperativeBusinessNumbers() throws Exception {
    for (String type : new String[] { "corporation", "coOperative" }) {
      OptOutSubmissionDataResource data = validData();
      data.setFarmType(new LabelValue(type, type));
      data.setBusinessTaxNumberBn("1234 56789");
      data.setSinNumber(null);
      assertTrue(OptOutSubmissionValidator.validate(data, client()).isEmpty());
      data.setBusinessTaxNumberBn("987654321");
      assertFalse(OptOutSubmissionValidator.validate(data, client()).isEmpty());
    }
  }

  @Test void validatesTrustAndCommunalOrganizationNumbers() throws Exception {
    for (String type : new String[] { "trust", "communalOrganization" }) {
      OptOutSubmissionDataResource data = validData();
      data.setFarmType(new LabelValue(type, type));
      data.setTrustNumber("12345678");
      assertTrue(OptOutSubmissionValidator.validate(data, client()).isEmpty());
      data.setTrustNumber("99999999");
      assertFalse(OptOutSubmissionValidator.validate(data, client()).isEmpty());
    }
  }

  @Test void routesUnverifiableBandIdentityForStaffReview() throws Exception {
    OptOutSubmissionDataResource data = validData();
    data.setFarmType(new LabelValue("Band farm", "bandFarm"));
    data.setBandNumber("123");
    assertTrue(OptOutSubmissionValidator.validate(data, client()).stream().anyMatch(e -> e.contains("staff verification")));
  }

  @Test void rejectsMissingClientFarmTypeSignatureAndReason() throws Exception {
    OptOutSubmissionDataResource data = validData();
    data.setFarmType(null);
    data.setAuthorizationSignature(null);
    data.setSignatureFullName("");
    data.setReasonForCancelling("unknown");
    List<String> errors = OptOutSubmissionValidator.validate(data, null);
    assertTrue(errors.size() >= 5);
  }

  @Test void requiresRepresentativeFieldsOnlyForTheDeathSection() throws Exception {
    OptOutSubmissionDataResource data = validData();
    assertTrue(OptOutSubmissionValidator.validate(data, client()).isEmpty());
    data.setReasonForCancelling("deathOfParticipant");
    data.setOnBehalfOfParticipant("yes");
    assertFalse(OptOutSubmissionValidator.validate(data, client()).isEmpty());
    data.setRepresentativeSignature("SAMPLE");
    data.setSignatureFirstName("Sample");
    data.setSignatureLastName("Executor");
    data.setRepresentativeSignatureDate("2026/10/29");
    data.setHowDoYouKnowTheParticipant("Executor");
    data.setSimplefile(new ObjectMapper().readTree("[{\"name\":\"certificate.pdf\",\"url\":\"SAMPLE\"}]"));
    assertTrue(OptOutSubmissionValidator.validate(data, client()).isEmpty());
  }

  @Test void requiresTheDeathCertificateOnlyForTheDeathReason() throws Exception {
    OptOutSubmissionDataResource data = validData();
    data.setReasonForCancelling("deathOfParticipant");
    data.setOnBehalfOfParticipant("yes");
    data.setRepresentativeSignature("SAMPLE");
    data.setSignatureFirstName("Sample");
    data.setSignatureLastName("Executor");
    data.setRepresentativeSignatureDate("2026/10/29");
    data.setHowDoYouKnowTheParticipant("Executor");
    for (String files : new String[] { null, "null", "[]", "[{}]", "{\"name\":\"certificate.pdf\"}" }) {
      data.setSimplefile(files == null ? null : new ObjectMapper().readTree(files));
      List<String> errors = OptOutSubmissionValidator.validate(data, client());
      assertTrue(errors.contains("A copy of the death certificate is required."), "files=" + files);
    }
    data.setSimplefile(new ObjectMapper().readTree("[{\"name\":\"certificate.pdf\",\"url\":\"SAMPLE\"}]"));
    assertTrue(OptOutSubmissionValidator.validate(data, client()).isEmpty());
    data.setReasonForCancelling("noLongerFarming");
    data.setSimplefile(null);
    assertTrue(OptOutSubmissionValidator.validate(data, client()).isEmpty());
  }

  @Test void rejectsDeathWhenTheFormWasNotCompletedOnTheParticipantsBehalf() throws Exception {
    String error = "Reason for cancelling is Death of participant, but the form was not completed on the participant's behalf.";
    OptOutSubmissionDataResource data = validData();
    data.setReasonForCancelling("deathOfParticipant");
    data.setOnBehalfOfParticipant("no");
    data.setSimplefile(new ObjectMapper().readTree("[{\"name\":\"certificate.pdf\",\"url\":\"SAMPLE\"}]"));
    assertEquals(java.util.Collections.singletonList(error), OptOutSubmissionValidator.validate(data, client()));
    data.setReasonForCancelling("noLongerFarming");
    assertTrue(OptOutSubmissionValidator.validate(data, client()).isEmpty());
  }

  @Test void readsTheSignatureKeys() throws Exception {
    String json = "{\"authorizationSignature\":\"P\",\"authorizationSignatureDate\":\"PD\","
        + "\"representativeSignature\":\"R\",\"representativeSignatureDate\":\"RD\"}";
    OptOutSubmissionDataResource data = new ObjectMapper().readValue(json, OptOutSubmissionDataResource.class);
    assertEquals("P", data.getAuthorizationSignature());
    assertEquals("PD", data.getAuthorizationSignatureDate());
    assertEquals("R", data.getRepresentativeSignature());
    assertEquals("RD", data.getRepresentativeSignatureDate());
    JsonNode templateData = new ObjectMapper().valueToTree(data);
    assertEquals("PD", templateData.path("signatureDate").asText());
    assertEquals("RD", templateData.path("signatureDate1").asText());
  }

  @Test void readsSignatureKeysFromEarlierFormVersions() throws Exception {
    String json = "{\"signature\":\"P\",\"signatureDate\":\"PD\",\"signature1\":\"R\",\"signatureDate1\":\"RD\"}";
    OptOutSubmissionDataResource data = new ObjectMapper().readValue(json, OptOutSubmissionDataResource.class);
    assertEquals("P", data.getAuthorizationSignature());
    assertEquals("PD", data.getAuthorizationSignatureDate());
    assertEquals("R", data.getRepresentativeSignature());
    assertEquals("RD", data.getRepresentativeSignatureDate());
  }

  @Test void nppResetSendsExplicitNullsAndOnlyTouchesAccountOptOutFields() {
    JsonNode json = new ObjectMapper().valueToTree(new CrmAccountOptOutResetResource());
    assertEquals(3, json.size());
    assertTrue(json.path("vsi_quitagristabilityprogram").isBoolean());
    assertFalse(json.path("vsi_quitagristabilityprogram").booleanValue());
    assertTrue(json.path("vsi_quitagristabilityprogramdate").isNull());
    assertTrue(json.path("vsi_QuitAgristabilityProgramYearApplied").isNull());
  }

  private static CrmAccountResource optedOutAccount(int year) throws Exception {
    return new ObjectMapper().readValue("{\"accountid\":\"account-1\",\"vsi_quitagristabilityprogram\":true,"
        + "\"_vsi_quitagristabilityprogramyearapplied_value\":\"year-" + year + "\"}", CrmAccountResource.class);
  }

  @Test void ordinaryAccountUpdatesOmitOptOutFields() throws Exception {
    ObjectMapper mapper = new ObjectMapper();
    CrmAccountResource ordinaryAccount = new CrmAccountResource();
    ordinaryAccount.setAccountid("account-1");
    assertEquals(mapper.writeValueAsString(ordinaryAccount), mapper.writeValueAsString(optedOutAccount(2026)));
  }

  @Test void regularNppClearsPriorYearOptOutAfterTaskCreation() throws Exception {
    NppHarness processor = new NppHarness();
    processor.finish(optedOutAccount(2025));
    assertEquals(Arrays.asList("task", "reset account-1", "processed"), processor.events);
  }

  @Test void lateNppClearsSameYearOptOutAfterTaskCreation() throws Exception {
    NppHarness processor = new NppHarness();
    processor.data.setLateParticipant(true);
    processor.finish(optedOutAccount(2026));
    assertEquals(Arrays.asList("late task", "reset account-1", "processed"), processor.events);
  }

  @Test void nppSkipsResetForNewAccountOrMissingAccountId() throws Exception {
    CrmAccountResource newAccount = new CrmAccountResource();
    newAccount.setAccountid("new-account");
    CrmAccountResource missingId = optedOutAccount(2025);
    missingId.setAccountid("");
    for (CrmAccountResource account : new CrmAccountResource[] {newAccount, missingId, null}) {
      NppHarness processor = new NppHarness();
      processor.finish(account);
      assertEquals(Arrays.asList("task", "processed"), processor.events);
    }
  }

  @Test void invalidNppDoesNotClearOptOut() throws Exception {
    NppHarness processor = new NppHarness();
    processor.core.account = optedOutAccount(2025);
    ChefsSubmission record = new ChefsSubmission();
    record.setSubmissionStatusCode(SUBMITTED);
    processor.getSubmissionRecordMap().put("request", record);
    // No farm type or productive units.
    processor.processSubmission(submission("request", processor.data));
    assertEquals(1, processor.core.validationTasks);
    assertEquals(Arrays.asList("invalid"), processor.events);
  }

  @Test void failedNppTaskLeavesOptOutUntouched() throws Exception {
    NppHarness processor = new NppHarness();
    processor.failTask = true;
    assertThrows(ServiceException.class, () -> processor.finish(optedOutAccount(2025)));
    assertEquals(Arrays.asList("task"), processor.events);
  }

  @Test void failedResetDoesNotMarkNppProcessed() throws Exception {
    NppHarness processor = new NppHarness();
    processor.failReset = true;
    assertThrows(ServiceException.class, () -> processor.finish(optedOutAccount(2025)));
    assertEquals(Arrays.asList("task", "reset account-1"), processor.events);
  }

  private static class NppHarness extends NppSubmissionProcessor {
    final NppSubmissionDataResource data = new NppSubmissionDataResource();
    final List<String> events = new ArrayList<>();
    boolean failTask;
    boolean failReset;
    final FakeCore core = new FakeCore() {
      @Override public CrmNppTaskResource createValidNppTask(CrmNppTaskResource task, String queue) throws ServiceException {
        events.add(task.getSubject().contains(" LATE ") ? "late task" : "task");
        if (failTask) throw new ServiceException("Task creation failed");
        return task;
      }
      @Override public void clearAccountOptOut(String id) throws ServiceException {
        events.add("reset " + id);
        if (failReset) throw new ServiceException("Reset failed");
      }
    };

    NppHarness() {
      super(null, ChefsConstants.USER_TYPE_BASIC_BCEID);
      crmDao = core;
      submissionRecordMap = new HashMap<>();
      data.setLateParticipant(false);
      data.setAgriStabilityAgriInvestPin(12345678);
      data.setFiscalYearEnd(Date.from(Instant.parse("2026-12-31T12:00:00Z")));
      data.setWhatIsYourMainFarmingActivity("cattle");
    }

    void finish(CrmAccountResource account) throws ServiceException {
      createValidNppTask(data, data.getAgriStabilityAgriInvestPin(), account, null, "request");
    }

    @Override protected Client getClientByParticipantPin(Integer pin) {
      Client participant = client();
      participant.setParticipantClassCode(ParticipantClassCodes.INDIVIDUAL);
      return participant;
    }
    @Override protected void setSubmissionProcessed(String guid, CrmTaskResource task) { events.add("processed"); }
    @Override protected void setSubmissionInvalid(String guid, CrmTaskResource task) { events.add("invalid"); }
  }

  @Test void accountPatchContainsOnlyTheFlowInputs() {
    JsonNode json = new ObjectMapper().valueToTree(
        new CrmAccountOptOutUpdateResource(LocalDate.of(2026, 12, 3), "year-2027"));
    assertEquals(3, json.size());
    assertTrue(json.path("vsi_quitagristabilityprogram").booleanValue());
    assertEquals("2026-12-03T08:00:00Z", json.path("vsi_quitagristabilityprogramdate").textValue());
    assertEquals("/vsi_programyears(year-2027)",
        json.path("vsi_QuitAgristabilityProgramYearApplied@odata.bind").textValue());
  }

  @Test void filesPdfAndResumesAfterFailureWithoutUpdatingTheAccountAgain() throws Exception {
    Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    processor.crm.failFiling = true;
    assertThrows(ServiceException.class, () -> processor.processSubmission(submission("request", validData())));
    assertEquals(1, processor.crm.updates);
    assertEquals(0, processor.crm.pdfsFiled);

    processor.crm.failFiling = false;
    processor.processSubmission(submission("request", validData()));
    assertEquals(PROCESSED, processor.getSubmissionRecordMap().get("request").getSubmissionStatusCode());
    assertNull(processor.getSubmissionRecordMap().get("request").getMainTaskGuid());
    assertEquals(Integer.valueOf(2027), processor.crm.requestedYear);
    assertEquals(AccountHandoff.ACKNOWLEDGED, processor.reservations.handoffs.get(ENROLMENT_ID));
    assertEquals(1, processor.crm.updates);
    assertEquals(1, processor.crm.pdfsFiled);
    assertEquals("/accounts(sample-account)", processor.crm.note.getObjectid_account());
    assertEquals("2027_Opt Out_12345678_Form.pdf", processor.crm.note.getFilename());
  }

  @Test void missingSubmissionDateRoutesToValidationBeforeAnyAccountUpdate() throws Exception {
    Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    SubmissionParentResource<OptOutSubmissionDataResource> metadata = submission("request", validData());
    metadata.setCreatedAt(null);
    processor.processSubmission(metadata);
    assertEquals(INVALID, processor.getSubmissionRecordMap().get("request").getSubmissionStatusCode());
    assertEquals(0, processor.crm.updates);
    assertEquals(0, processor.crm.pdfsFiled);
    assertTrue(processor.reservations.owners.isEmpty());
  }

  @Test void preventsAnotherFormFromOptingOutTheSameParticipantYear() throws Exception {
    Reservations reservations = new Reservations();
    Harness first = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, reservations);
    first.processSubmission(submission("request-1", validData()));
    Harness second = new Harness(ChefsConstants.USER_TYPE_IDIR, reservations);
    OptOutSubmissionDataResource data = validData();
    data.setOrigin("internal"); data.setInternalMethod("chefsForm"); data.setEnvironment("DEV");
    second.processSubmission(submission("request-2", data));
    assertEquals(DUPLICATE, second.getSubmissionRecordMap().get("request-2").getSubmissionStatusCode());
    assertEquals(0, second.crm.updates);
    assertEquals(1, second.crm.validationTasks);
  }

  @Test void allowsAnotherYearOnTheSameParticipant() throws Exception {
    Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    processor.processSubmission(submission("request-1", validData()));
    processor.crm.enrolment.setVsi_participantprogramyearid("22222222-2222-4222-8222-222222222222");
    OptOutSubmissionDataResource nextYear = validData();
    nextYear.setIWouldLikeToOptOutOfAgriStabilityForFollowingProgramYear("2026");
    processor.processSubmission(submission("request-2", nextYear));
    assertEquals(2, processor.crm.updates);
    assertEquals(2, processor.reservations.owners.size());
  }

  @Test void rejectsInvalidIdentityBeforeAnyCoreWriteOrReservation() throws Exception {
    Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    OptOutSubmissionDataResource data = validData(); data.setSinNumber("999999999");
    processor.processSubmission(submission("request", data));
    assertEquals(INVALID, processor.getSubmissionRecordMap().get("request").getSubmissionStatusCode());
    assertEquals(0, processor.crm.updates);
    assertTrue(processor.reservations.owners.isEmpty());
  }

  @Test void routesMissingCoreAccountAndEnrolmentToValidation() throws Exception {
    for (boolean missingAccount : new boolean[] { true, false }) {
      Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
      if (missingAccount) processor.crm.account = null; else processor.crm.enrolment = null;
      processor.processSubmission(submission("request", validData()));
      assertEquals(INVALID, processor.getSubmissionRecordMap().get("request").getSubmissionStatusCode());
      assertEquals(0, processor.crm.updates);
      assertTrue(processor.reservations.owners.isEmpty());
    }
  }

  @Test void aLostAccountResponseRequiresReconciliationEvenIfTheAccountChanges() throws Exception {
    Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    processor.crm.failAfterApplying = true;
    assertThrows(ServiceException.class, () -> processor.processSubmission(submission("request", validData())));
    assertEquals("request", processor.reservations.owners.get(ENROLMENT_ID));
    assertEquals(AccountHandoff.PENDING, processor.reservations.handoffs.get(ENROLMENT_ID));

    processor.crm.failAfterApplying = false;
    ServiceException error = assertThrows(ServiceException.class,
        () -> processor.processSubmission(submission("request", validData())));
    assertTrue(error.getMessage().contains("needs reconciliation"));
    assertEquals(1, processor.crm.updates);
    assertEquals(0, processor.crm.pdfsFiled);
  }

  @Test void anAcknowledgedHandoffCanResumePdfFilingAfterStaffReconciliation() throws Exception {
    Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    processor.crm.failAfterApplying = true;
    assertThrows(ServiceException.class, () -> processor.processSubmission(submission("request", validData())));

    processor.reservations.acknowledgeAccountHandoff(null, ENROLMENT_ID);
    processor.crm.failAfterApplying = false;
    processor.processSubmission(submission("request", validData()));
    assertEquals(PROCESSED, processor.getSubmissionRecordMap().get("request").getSubmissionStatusCode());
    assertEquals(1, processor.crm.updates);
    assertEquals(1, processor.crm.pdfsFiled);
  }

  @Test void matchingAccountValuesDoNotSuppressTheFirstHandoff() throws Exception {
    Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    ObjectMapper mapper = new ObjectMapper();
    processor.crm.account = mapper.convertValue(mapper.createObjectNode()
        .put("accountid", "sample-account")
        .put("vsi_quitagristabilityprogram", true)
        .put("vsi_quitagristabilityprogramdate", "2026-12-03T08:00:00Z")
        .put("_vsi_quitagristabilityprogramyearapplied_value", "year-2027"), CrmAccountResource.class);
    processor.processSubmission(submission("request", validData()));
    assertEquals(1, processor.crm.updates);
    assertEquals(AccountHandoff.ACKNOWLEDGED, processor.reservations.handoffs.get(ENROLMENT_ID));
  }

  @Test void resumesASavedLegacyTaskWithoutSendingAnAccountPatch() throws Exception {
    for (boolean alreadyQueued : new boolean[] { false, true }) {
      Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
      ChefsSubmission record = processor.seedLegacySubmission("request", "legacy-task");
      if (alreadyQueued) processor.crm.queuedTaskId = "legacy-task";

      processor.processSubmission(submission("request", validData()));
      assertEquals(PROCESSED, record.getSubmissionStatusCode());
      assertEquals("legacy-task", processor.crm.queuedTaskId);
      assertEquals(alreadyQueued ? 0 : 1, processor.crm.queueWrites);
      assertEquals(0, processor.crm.updates);
      assertEquals(1, processor.crm.pdfsFiled);
    }
  }

  @Test void recoversALegacyTaskCreatedBeforeItsGuidWasSaved() throws Exception {
    Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    ChefsSubmission record = processor.seedLegacySubmission("request", null);
    processor.crm.legacyTaskId = UUID.nameUUIDFromBytes(
        "farms-opt-out-task:request".getBytes(StandardCharsets.UTF_8)).toString();

    processor.processSubmission(submission("request", validData()));
    assertEquals(processor.crm.legacyTaskId, record.getMainTaskGuid());
    assertEquals(processor.crm.legacyTaskId, processor.crm.queuedTaskId);
    assertEquals(0, processor.crm.updates);
    assertEquals(PROCESSED, record.getSubmissionStatusCode());
  }

  @Test void doesNotProcessDraftsDeletedOrPreviouslyProcessedSubmissions() throws Exception {
    Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    SubmissionParentResource<OptOutSubmissionDataResource> metadata = submission("request", validData());
    metadata.setDraft(true); processor.processSubmission(metadata);
    metadata.setDraft(false); metadata.setDeleted(true); processor.processSubmission(metadata);
    assertTrue(processor.getSubmissionRecordMap().isEmpty());
    metadata.setDeleted(false); processor.processSubmission(metadata); processor.processSubmission(metadata);
    assertEquals(1, processor.crm.updates);
  }

  @Test void refusesToChangeTheTargetEnrolmentAfterAnUncertainCoreUpdate() throws Exception {
    Harness processor = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    processor.crm.failAfterApplying = true;
    assertThrows(ServiceException.class, () -> processor.processSubmission(submission("request", validData())));
    processor.crm.failAfterApplying = false;
    processor.crm.enrolment.setVsi_participantprogramyearid("22222222-2222-4222-8222-222222222222");
    OptOutSubmissionDataResource changed = validData(); changed.setIWouldLikeToOptOutOfAgriStabilityForFollowingProgramYear("2026");
    processor.processSubmission(submission("request", changed));
    assertEquals(INVALID, processor.getSubmissionRecordMap().get("request").getSubmissionStatusCode());
    assertEquals(1, processor.crm.updates);
  }

  @Test void credentialsUseSeparateIdentitySettings() {
    ChefsFormCredentials idir = ChefsConfigurationUtil.getInstance().getFormCredentials(ChefsFormTypeCodes.OPT_OUT, ChefsConstants.USER_TYPE_IDIR);
    ChefsFormCredentials bceid = ChefsConfigurationUtil.getInstance().getFormCredentials(ChefsFormTypeCodes.OPT_OUT, ChefsConstants.USER_TYPE_BASIC_BCEID);
    assertEquals(ConfigurationKeys.CHEFS_OPT_OUT_IDIR_FORM_API_KEY, idir.getApiKey());
    assertEquals(ConfigurationKeys.CHEFS_OPT_OUT_BASIC_BCEID_FORM_API_KEY, bceid.getApiKey());
  }

  @Test void retainsTheExistingEnvironmentAndDisabledBceidRules() throws Exception {
    Harness bceid = new Harness(ChefsConstants.USER_TYPE_BASIC_BCEID, new Reservations());
    bceid.setBasicBCeIDFormsEnabled(false);
    assertFalse(bceid.checkEnvironment(submission("disabled", validData())));
    assertEquals(OTHER_ENV, bceid.getSubmissionRecordMap().get("disabled").getSubmissionStatusCode());
    Harness idir = new Harness(ChefsConstants.USER_TYPE_IDIR, new Reservations());
    assertTrue(idir.checkEnvironment(submission("no-admin", validData())));
    assertTrue(idir.getSubmissionRecordMap().isEmpty());
    OptOutSubmissionDataResource staff = validData();
    staff.setOrigin("internal"); staff.setInternalMethod("chefsForm"); staff.setEnvironment("DEV");
    assertTrue(idir.checkEnvironment(submission("staff", staff)));
    staff.setEnvironment("DLVR");
    assertFalse(idir.checkEnvironment(submission("other-env", staff)));
  }

  @Test void theSuppliedSchemaWorksForIdirWithoutStaffOnlyFields() throws Exception {
    Harness idir = new Harness(ChefsConstants.USER_TYPE_IDIR, new Reservations());
    idir.processSubmission(submission("idir", validData()));
    assertEquals(PROCESSED, idir.getSubmissionRecordMap().get("idir").getSubmissionStatusCode());
    assertEquals("N", idir.getSubmissionRecordMap().get("idir").getBceidFormInd());
  }

  @Test void unactivatedFormsAreLeftUnconsumed() throws Exception {
    optOutEnabled = false;
    try {
      Harness processor = new Harness(ChefsConstants.USER_TYPE_IDIR, new Reservations());
      processor.processSubmission(submission("request", validData()));
      assertTrue(processor.getSubmissionRecordMap().isEmpty());
      assertEquals(0, processor.crm.updates);
    } finally { optOutEnabled = true; }
  }

  private static class Reservations extends OptOutSubmissionDAO {
    final Map<String, String> owners = new HashMap<>();
    final Map<Integer, String> targets = new HashMap<>();
    final Map<String, AccountHandoff> handoffs = new HashMap<>();
    @Override public AccountHandoff readAccountHandoff(Connection c, String id) { return handoffs.get(id); }
    @Override public boolean startAccountHandoff(Connection c, String id) {
      return handoffs.putIfAbsent(id, AccountHandoff.PENDING) == null;
    }
    @Override public void acknowledgeAccountHandoff(Connection c, String id) {
      assertTrue(handoffs.replace(id, AccountHandoff.PENDING, AccountHandoff.ACKNOWLEDGED));
    }
    @Override public String readEnrolmentForSubmission(Connection c, Integer id) { return targets.get(id); }
    @Override public String claimEnrolment(Connection c, String enrolment, Integer id, String guid, String user) {
      if (!owners.containsKey(enrolment)) { owners.put(enrolment, guid); targets.put(id, enrolment); }
      return owners.get(enrolment);
    }
  }

  private static class Harness extends OptOutSubmissionProcessor {
    final FakeCore crm = new FakeCore();
    final Reservations reservations;
    int pdfsRendered;
    Harness(String identity, Reservations reservations) {
      super(null, identity);
      this.reservations = reservations; optOutDao = reservations; crmDao = crm;
      submissionRecordMap = new HashMap<>();
      chefsDatabaseDao = new ChefsDatabaseDAO() {
        @Override public Collection<String> readSubmissionGuidsForPinAndProgramYear(Connection c, String type, Integer pin, Integer year, String guid) {
          return new ArrayList<>();
        }
      };
    }
    ChefsSubmission seedLegacySubmission(String guid, String taskId) throws Exception {
      ChefsSubmission record = newSubmissionRecord(guid);
      record.setMainTaskGuid(taskId);
      reservations.claimEnrolment(null, ENROLMENT_ID, record.getSubmissionId(), guid, "test");
      return record;
    }
    @Override protected String generatePdf(SubmissionParentResource<OptOutSubmissionDataResource> metadata, String filename) {
      pdfsRendered++;
      return "JVBERg==";
    }
    @Override protected Client readClient(Integer pin) { return client(); }
    @Override protected String getValidationQueueId() { return "local-validation"; }
    @Override protected ChefsSubmission createOrUpdateSubmission(ChefsSubmission record) {
      if (record.getSubmissionId() == null) record.setSubmissionId(Math.abs(record.getSubmissionGuid().hashCode()));
      submissionRecordMap.put(record.getSubmissionGuid(), record);
      return record;
    }
  }

  private static class FakeCore extends CrmRestApiDao {
    CrmAccountResource account = new CrmAccountResource();
    CrmEnrolmentResource enrolment = new CrmEnrolmentResource();
    int updates; int validationTasks; Integer requestedYear;
    boolean failAfterApplying;
    FakeCore() { account.setAccountid("sample-account"); enrolment.setVsi_participantprogramyearid(ENROLMENT_ID); }
    CrmAccountAnnotationResource note;
    int pdfsFiled;
    boolean failFiling;
    String legacyTaskId;
    String queuedTaskId;
    int queueWrites;
    @Override public CrmTaskResource getTask(String id) {
      if (!id.equals(legacyTaskId)) return null;
      CrmTaskResource task = new CrmTaskResource();
      task.setActivityId(id);
      return task;
    }
    @Override public CrmQueueResource getQueueByName(String name) {
      CrmQueueResource queue = new CrmQueueResource();
      queue.setQueueId("opt-out-queue");
      return queue;
    }
    @Override public void ensureTaskQueued(String id, String queueId) {
      assertEquals("opt-out-queue", queueId);
      if (!id.equals(queuedTaskId)) {
        queuedTaskId = id;
        queueWrites++;
      }
    }
    @Override public <T> T uploadFileToNote(T value) throws ServiceException {
      if (failFiling) throw new ServiceException("Simulated PDF filing failure");
      pdfsFiled++;
      note = (CrmAccountAnnotationResource) value;
      return value;
    }
    @Override public CrmAccountResource getAccountByPin(int pin) { return account; }
    @Override public CrmProgramYearResource getProgramYear(int year) {
      requestedYear = year;
      CrmProgramYearResource resource = new CrmProgramYearResource(); resource.setVsi_programyearid("year-" + year); return resource;
    }
    @Override public CrmEnrolmentResource getEnrolment(String yearId, String accountId) { return enrolment; }
    @Override public void updateAccountOptOut(String id, LocalDate date, String yearId) throws ServiceException {
      assertEquals(account.getAccountid(), id);
      assertEquals(LocalDate.of(2026, 12, 3), date);
      assertEquals("year-" + requestedYear, yearId);
      updates++;
      if (failAfterApplying) throw new ServiceException("Simulated lost response");
    }
    @Override public CrmValidationErrorResource getValidationErrorBySubmissionGuid(String guid) { return null; }
    @Override public CrmValidationErrorResource createValidationErrorTask(CrmValidationErrorResource task, String queue) {
      validationTasks++; task.setActivityId("sample-validation-" + validationTasks); return task;
    }
  }
}
