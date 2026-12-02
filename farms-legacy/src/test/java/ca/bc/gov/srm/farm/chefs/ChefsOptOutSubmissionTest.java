package ca.bc.gov.srm.farm.chefs;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import ca.bc.gov.srm.farm.chefs.database.ChefsFormTypeCodes;
import ca.bc.gov.srm.farm.chefs.database.ChefsSubmissionStatusCodes;
import ca.bc.gov.srm.farm.chefs.processor.OptOutSubmissionProcessor;
import ca.bc.gov.srm.farm.configuration.ConfigurationKeys;
import ca.bc.gov.srm.farm.configuration.ConfigurationUtility;
import ca.bc.gov.srm.farm.crm.CrmConstants;
import ca.bc.gov.srm.farm.crm.CrmRestApiDao;
import ca.bc.gov.srm.farm.crm.resource.CrmAccountResource;
import ca.bc.gov.srm.farm.crm.resource.CrmEnrolmentResource;
import ca.bc.gov.srm.farm.crm.resource.CrmProgramYearResource;
import ca.bc.gov.srm.farm.crm.resource.CrmQueueItemResource;
import ca.bc.gov.srm.farm.crm.resource.CrmResource;
import ca.bc.gov.srm.farm.crm.resource.CrmTaskResource;
import ca.bc.gov.srm.farm.crm.resource.CrmValidationErrorResource;
import ca.bc.gov.srm.farm.dao.OptOutSubmissionDAO;
import ca.bc.gov.srm.farm.domain.Client;
import ca.bc.gov.srm.farm.domain.chefs.ChefsSubmission;
import ca.bc.gov.srm.farm.exception.ServiceException;

/** Synthetic IDIR submissions against the existing Individual DEV fixture, Oracle, CORE and CDOGS. */
public class ChefsOptOutSubmissionTest extends ChefsSubmissionTest {
  private int pin;
  private static final String FIXTURE_SIN = "999999999";
  private final ObjectMapper mapper = new ObjectMapper();
  private final OptOutSubmissionDAO reservations = new OptOutSubmissionDAO();
  private final List<String> submissions = new ArrayList<>();
  private final List<String> uploadedNotes = new ArrayList<>();
  private ConfigurationUtility settings;
  private String accountId;
  private String yearId;
  private int year;
  private String enrolmentId;
  private Integer originalStatus;

  @Override protected String getChefsFormType() { return ChefsFormTypeCodes.OPT_OUT; }

  @BeforeEach
  public void findFixture() throws Exception {
    submissions.clear();
    uploadedNotes.clear();
    settings = ConfigurationUtility.getInstance();
    assertEquals("DEV", settings.getValue(ConfigurationKeys.ENVIRONMENT_NAME));
    pin = 3778842;
    assertEquals(FIXTURE_SIN, readDAO.readClient(pin).getSin(), "Expected the synthetic Individual fixture");
    accountId = crmDao.getAccountByPin(pin).getAccountid();
    year = 2026;
    CrmProgramYearResource firstYear = crmDao.getProgramYear(year);
    yearId = firstYear == null ? null : firstYear.getVsi_programyearid();
    enrolmentId = null;
    originalStatus = currentStatus();
  }

  private boolean findEligibleYear() throws Exception {
    for (int candidate : Arrays.asList(2026, 2027)) {
      CrmProgramYearResource programYear = crmDao.getProgramYear(candidate);
      if (programYear == null) continue;
      CrmEnrolmentResource enrolment = crmDao.getEnrolment(programYear.getVsi_programyearid(), accountId);
      if (enrolment == null || enrolment.getEnrolmentStatusCode() == null
          || enrolment.getEnrolmentStatusCode() == CrmConstants.ENROLMENT_STATUS_CODE_OPTED_OUT) continue;
      year = candidate;
      yearId = programYear.getVsi_programyearid();
      enrolmentId = enrolment.getVsi_participantprogramyearid();
      originalStatus = enrolment.getEnrolmentStatusCode();
      return true;
    }
    return false;
  }

  @Test
  public void filesExternalSubmissionAndRejectsSecondRequestForSameYear() throws Exception {
    String template = settings.getValue(ConfigurationKeys.CDOGS_OPT_OUT_TEMPLATE_GUID);

    if (!findEligibleYear()) {
      // Other established CHEFS fixtures may have a supported year after DEV refreshes.
      for (int candidatePin : Arrays.asList(3693470, 31415926, 98765675)) {
        Client client = readDAO.readClient(candidatePin);
        if (client == null || !FIXTURE_SIN.equals(client.getSin())) continue;
        CrmAccountResource account = crmDao.getAccountByPin(candidatePin);
        if (account == null) continue;
        accountId = account.getAccountid();
        pin = candidatePin;
        if (findEligibleYear()) break;
      }
    }
    String queue = settings.getValue(ConfigurationKeys.CRM_QUEUES_OPT_OUT);
    assertAll("DEV prerequisites for successful filing",
        () -> assertNotNull(enrolmentId, "A synthetic Individual fixture needs an eligible 2026 or 2027 enrolment"),
        () -> assertTrue(template != null && !template.trim().isEmpty() && !"placeholder".equals(template),
            "Configure the DEV CDOGS Opt Out template identifier"),
        () -> {
          assertNotNull(queue, "Configure the DEV CORE Opt Out queue");
          assertNotNull(crmDao.getQueueByName(queue), "Configured Opt Out queue must exist in CORE DEV");
        });
    ChefsSubmission accepted = submit(FIXTURE_SIN);
    assertEquals(ChefsSubmissionStatusCodes.PROCESSED, accepted.getSubmissionStatusCode());
    assertEquals(enrolmentId, reservation(accepted));
    assertEquals(Integer.valueOf(CrmConstants.ENROLMENT_STATUS_CODE_OPTED_OUT), currentStatus());
    CrmTaskResource task = crmDao.getTask(accepted.getMainTaskGuid());
    assertEquals(year + " OPT OUT " + pin, task.getSubject());
    assertTrue(task.getDescription().contains(accepted.getSubmissionGuid()));
    assertQueue(task.getActivityId(), ConfigurationKeys.CRM_QUEUES_OPT_OUT);
    assertEquals(1, uploadedNotes.size());
    FiledNote pdf = crmDao.getResourceById(crmConfig.getAnnotationUrl(), uploadedNotes.get(0), FiledNote.class);
    assertEquals(accountId, pdf.account);
    assertEquals(year + "_Opt Out_" + pin + "_Form.pdf", pdf.filename);
    assertTrue(new String(Base64.getDecoder().decode(pdf.documentbody), StandardCharsets.ISO_8859_1).startsWith("%PDF-"));

    ChefsSubmission duplicate = submit(FIXTURE_SIN);
    assertValidation(duplicate, ChefsSubmissionStatusCodes.DUPLICATE);
    assertEquals(enrolmentId, reservation(accepted));
    assertEquals(1, uploadedNotes.size());
    assertEquals(1, tasksFor(accepted.getSubmissionGuid()).size());
    assertTrue(tasksFor(duplicate.getSubmissionGuid()).isEmpty());
  }

  @Test
  public void invalidIdentityRoutesToValidationWithoutChangingEnrolment() throws Exception {
    ChefsSubmission invalid = submit("123456789");
    assertValidation(invalid, ChefsSubmissionStatusCodes.INVALID);
    assertEquals(originalStatus, currentStatus());
    assertTrue(uploadedNotes.isEmpty());
    assertTrue(tasksFor(invalid.getSubmissionGuid()).isEmpty());
  }

  private void assertValidation(ChefsSubmission record, String status) throws Exception {
    assertEquals(status, record.getSubmissionStatusCode());
    assertNull(record.getMainTaskGuid());
    assertNull(reservation(record));
    CrmTaskResource validation = crmDao.getValidationErrorBySubmissionGuid(record.getSubmissionGuid());
    assertNotNull(validation);
    assertEquals(validation.getActivityId(), record.getValidationTaskGuid());
    assertQueue(validation.getActivityId(), ConfigurationKeys.CRM_QUEUES_OPT_OUT_VALIDATION);
  }

  private void assertQueue(String taskId, String setting) throws Exception {
    String queueId = crmDao.getQueueByName(settings.getValue(setting)).getQueueId();
    String url = crmConfig.getQueueItemLookupUrl(taskId) + "%20and%20_queueid_value%20eq%20" + queueId;
    assertNotNull(crmDao.getFirstResource(url, CrmQueueItemResource.class), "Expected task in " + settings.getValue(setting));
  }

  private String reservation(ChefsSubmission record) throws Exception {
    return reservations.readEnrolmentForSubmission(conn, record.getSubmissionId());
  }

  private Integer currentStatus() throws Exception {
    CrmEnrolmentResource row = yearId == null ? null : crmDao.getEnrolment(yearId, accountId);
    return row == null ? null : row.getEnrolmentStatusCode();
  }

  private List<CrmTaskResource> tasksFor(String guid) throws Exception {
    String query = "?$filter=contains(description,'" + guid + "')&$select=activityid";
    return crmDao.getListResource(crmConfig.getTaskUrl() + query, CrmTaskResource.class).getList();
  }

  private ChefsSubmission submit(String sin) throws Exception {
    String guid = UUID.randomUUID().toString();
    submissions.add(guid);
    ObjectNode wrapper = mapper.createObjectNode();
    ObjectNode metadata = wrapper.putObject("submission");
    metadata.put("id", guid).put("draft", false).put("deleted", false);
    ObjectNode data = metadata.putObject("submission").putObject("data");
    data.put("participantName", "SAMPLE Farmer").put("agriStabilityAgriInvestPin", pin).put("sinNumber", sin);
    data.putObject("farmType").put("value", "individual").put("label", "Individual");
    data.put("provinceTerritoryOfMainFarmstead", "BC").put("reasonForCancelling", "noLongerFarming");
    data.put("iWouldLikeToOptOutOfAgriStabilityForFollowingProgramYear", String.valueOf(year));
    data.put("signatureFullName", "SAMPLE Farmer").put("authorizationSignatureDate", year + "-01-01");
    data.put("authorizationSignature", "data:image/png;base64,"
        + "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=");
    Processor processor = new Processor();
    processor.setUser("OPT_TEST_" + guid.substring(0, 8));
    processor.setItemResourceMap(buildSubmissionItemResourceMap(guid));
    processor.loadSubmissionsFromDatabase();
    processor.processSubmission(guid, mapper.writeValueAsString(wrapper));
    ChefsSubmission record = chefsDatabaseDao.readSubmissionByGuid(conn, guid);
    assertNotNull(record);
    return record;
  }

  private class Processor extends OptOutSubmissionProcessor {
    Processor() {
      super(ChefsOptOutSubmissionTest.this.conn, ChefsConstants.USER_TYPE_IDIR);
      // Enable only this processor instance while shared polling stays under DEV configuration.
      configUtil = new ConfigurationUtility() {
        @Override public void initialize(Object resource) { }
        @Override public String getEnvironment() { return settings.getEnvironment(); }
        @Override public String getValue(String key) { return settings.getValue(key); }
        @Override public boolean getBoolean(String key) {
          return ConfigurationKeys.CHEFS_OPT_OUT_ENABLED.equals(key) || settings.getBoolean(key);
        }
      };
      // A successful Dataverse POST returns the new note URL. Record its exact ID for readback
      // and cleanup even if the DAO's subsequent GET fails.
      crmDao = new CrmRestApiDao() {
        @Override protected <T> T getResource(String url, JavaType type) throws ServiceException {
          String prefix = ChefsOptOutSubmissionTest.this.crmConfig.getAnnotationUrl() + "(";
          if (url.startsWith(prefix) && url.endsWith(")")) {
            uploadedNotes.add(UUID.fromString(url.substring(prefix.length(), url.length() - 1)).toString());
          }
          return super.getResource(url, type);
        }
      };
    }

    @Override public void processSubmission(String guid, String json) throws ServiceException {
      super.processSubmission(guid, json);
    }
  }

  public static class FiledNote extends CrmResource {
    @JsonProperty("_objectid_value") public String account;
    public String filename;
    public String documentbody;
  }

  @AfterEach
  public void cleanUpRun() {
    List<Executable> cleanup = new ArrayList<>();
    for (String id : uploadedNotes) cleanup.add(() -> crmDao.delete(crmConfig.getAnnotationUrl() + "(" + id + ")"));
    for (String guid : submissions) {
      cleanup.add(() -> {
        for (CrmTaskResource task : tasksFor(guid)) crmDao.delete(crmConfig.getTaskUrl() + "(" + task.getActivityId() + ")");
      });
      cleanup.add(() -> {
        for (CrmValidationErrorResource task : crmDao.getValidationErrorListBySubmissionGuid(guid, false).getList()) {
          crmDao.deleteValidationErrorTask(task.getActivityId());
        }
      });
      cleanup.add(() -> {
        ChefsSubmission record = chefsDatabaseDao.readSubmissionByGuid(conn, guid);
        if (record != null && enrolmentId != null && enrolmentId.equals(reservation(record))
            && Integer.valueOf(CrmConstants.ENROLMENT_STATUS_CODE_OPTED_OUT).equals(currentStatus())) {
          crmDao.updateEnrolmentStatus(enrolmentId, originalStatus);
          assertEquals(originalStatus, currentStatus());
        }
        chefsDatabaseDao.deleteSubmissions(conn, guid);
        conn.commit();
        assertNull(chefsDatabaseDao.readSubmissionByGuid(conn, guid));
      });
    }
    assertAll("Clean up only submissions and CORE records created by this test", cleanup);
  }
}
