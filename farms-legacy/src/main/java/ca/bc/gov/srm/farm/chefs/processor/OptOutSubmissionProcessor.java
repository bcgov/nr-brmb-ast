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
package ca.bc.gov.srm.farm.chefs.processor;

import static ca.bc.gov.srm.farm.chefs.database.ChefsSubmissionStatusCodes.*;
import static ca.bc.gov.srm.farm.chefs.forms.OptOutFormConstants.*;
import static ca.bc.gov.srm.farm.chefs.forms.ChefsFormConstants.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.apache.commons.io.IOUtils;

import ca.bc.gov.srm.farm.chefs.ChefsConstants;
import ca.bc.gov.srm.farm.chefs.database.ChefsFormTypeCodes;
import ca.bc.gov.srm.farm.chefs.resource.optOut.OptOutSubmissionDataResource;
import ca.bc.gov.srm.farm.chefs.resource.submission.ChefsSubmissionDataResource;
import ca.bc.gov.srm.farm.chefs.resource.submission.SubmissionParentResource;
import ca.bc.gov.srm.farm.configuration.ConfigurationKeys;
import ca.bc.gov.srm.farm.crm.CrmConstants;
import ca.bc.gov.srm.farm.crm.resource.CrmAccountAnnotationResource;
import ca.bc.gov.srm.farm.crm.resource.CrmAccountResource;
import ca.bc.gov.srm.farm.crm.resource.CrmEnrolmentResource;
import ca.bc.gov.srm.farm.crm.resource.CrmProgramYearResource;
import ca.bc.gov.srm.farm.crm.resource.CrmQueueResource;
import ca.bc.gov.srm.farm.crm.resource.CrmTaskResource;
import ca.bc.gov.srm.farm.crm.resource.CrmValidationErrorResource;
import ca.bc.gov.srm.farm.dao.OptOutSubmissionDAO;
import ca.bc.gov.srm.farm.dao.OptOutSubmissionDAO.AccountHandoff;
import ca.bc.gov.srm.farm.domain.Client;
import ca.bc.gov.srm.farm.domain.chefs.ChefsSubmission;
import ca.bc.gov.srm.farm.exception.ServiceException;
import ca.bc.gov.srm.farm.service.ServiceFactory;

public class OptOutSubmissionProcessor extends ChefsSubmissionProcessor<OptOutSubmissionDataResource> {
  protected OptOutSubmissionDAO optOutDao = new OptOutSubmissionDAO();
  private String validationQueueId;

  public OptOutSubmissionProcessor(Connection connection, String formUserType) {
    super(ChefsFormTypeCodes.OPT_OUT, FORM_SHORT_NAME, FORM_LONG_NAME, formUserType, connection);
  }

  @Override
  protected void processSubmission(String submissionGuid, String response) throws ServiceException {
    processSubmission(getSubmissionMetaData(response, OptOutSubmissionDataResource.class));
  }

  public CrmTaskResource processSubmission(SubmissionParentResource<OptOutSubmissionDataResource> metadata) throws ServiceException {
    if (!checkEnvironment(metadata)) return null;
    OptOutSubmissionDataResource data = metadata.getSubmission().getData();
    String guid = metadata.getSubmissionGuid();
    data.setSubmissionGuid(guid);
    data.setParsedProgramYear(data.getYear());
    ChefsSubmissionProcessData decision = shouldProcessSubmission(guid, data, submissionRecordMap.get(guid));
    if (!Boolean.TRUE.equals(decision.getProcess())) return decision.getValidationErrorTask();

    ChefsSubmission record = decision.getChefsSubmission();
    if (record == null) record = newSubmissionRecord(guid);
    Client client = readClient(data.getParticipantPin());
    CrmAccountResource account = data.getParticipantPin() == null ? null : getCrmAccountByParticipantPin(data.getParticipantPin());
    List<String> errors = OptOutSubmissionValidator.validate(data, client);
    if (account == null) errors.add("PIN not found in CORE.");
    if (!errors.isEmpty()) return recordValidationFailure(record, account, data, errors, INVALID);

    CrmProgramYearResource year = crmDao.getProgramYear(data.getYear());
    CrmEnrolmentResource enrolment = year == null ? null : crmDao.getEnrolment(year.getVsi_programyearid(), account.getAccountid());
    if (enrolment == null || enrolment.getVsi_participantprogramyearid() == null) {
      errors.add("No CORE enrolment exists for the selected participant and program year.");
      return recordValidationFailure(record, account, data, errors, INVALID);
    }
    if (metadata.getCreatedAt() == null) {
      errors.add("The CHEFS submission date is missing.");
      return recordValidationFailure(record, account, data, errors, INVALID);
    }
    LocalDate optOutDate = metadata.getCreatedAt().toInstant()
        .atZone(ZoneId.of("America/Vancouver")).toLocalDate();
    String enrolmentId = UUID.fromString(enrolment.getVsi_participantprogramyearid()).toString();
    String owner;
    String previous;
    try {
      previous = optOutDao.readEnrolmentForSubmission(connection, record.getSubmissionId());
      if (previous != null && !previous.equals(enrolmentId)) {
        errors.add("This request already started processing a different participant or program year. Staff review is required.");
        return recordValidationFailure(record, account, data, errors, INVALID);
      }
      owner = optOutDao.claimEnrolment(connection, enrolmentId, record.getSubmissionId(), guid, user);
    } catch (Exception e) {
      throw new ServiceException(e);
    }
    if (!guid.equals(owner)) {
      errors.add("An Opt Out request already exists for this participant and program year: " + owner);
      return recordValidationFailure(record, account, data, errors, DUPLICATE);
    }

    AccountHandoff handoff = optOutDao.readAccountHandoff(connection, enrolmentId);
    if (handoff == AccountHandoff.PENDING) {
      throw new ServiceException("CORE Account Opt Out update needs reconciliation before retrying.");
    }
    if (handoff == null && !resumeLegacyTask(record, previous != null)) {
      if (previous != null && Integer.valueOf(CrmConstants.ENROLMENT_STATUS_CODE_OPTED_OUT)
          .equals(enrolment.getEnrolmentStatusCode())) {
        throw new ServiceException("An earlier Opt Out attempt may have updated CORE. Reconcile it before retrying.");
      }
      // Commit the attempt before calling CORE. A lost response cannot be retried automatically.
      if (!optOutDao.startAccountHandoff(connection, enrolmentId)) return null;
      try {
        crmDao.updateAccountOptOut(account.getAccountid(), optOutDate, year.getVsi_programyearid());
        optOutDao.acknowledgeAccountHandoff(connection, enrolmentId);
      } catch (ServiceException e) {
        throw new ServiceException("CORE Account Opt Out update needs reconciliation before retrying.", e);
      }
    }

    // File the PDF on the participant's CORE account for both internal and external submissions.
    fileSubmission(metadata, account.getAccountid());
    record.setSubmissionStatusCode(PROCESSED);
    createOrUpdateSubmission(record);
    return null;
  }

  private boolean resumeLegacyTask(ChefsSubmission record, boolean hasPriorReservation) throws ServiceException {
    String taskId = record.getMainTaskGuid();
    if (taskId == null && hasPriorReservation) {
      // The old processor could create its deterministic task before saving the GUID in FARMS.
      String priorTaskId = UUID.nameUUIDFromBytes(
          ("farms-opt-out-task:" + record.getSubmissionGuid()).getBytes(StandardCharsets.UTF_8)).toString();
      if (crmDao.getTask(priorTaskId) != null) {
        taskId = priorTaskId;
        record.setMainTaskGuid(taskId);
        createOrUpdateSubmission(record);
      }
    }
    if (taskId == null) return false;

    // A task already created by FARMS must finish through the old queue path.
    String queueName = configUtil.getValue(ConfigurationKeys.CRM_QUEUES_OPT_OUT);
    CrmQueueResource queue = crmDao.getQueueByName(queueName);
    if (queue == null) throw new ServiceException("Opt Out queue was not found: " + queueName);
    crmDao.ensureTaskQueued(taskId, queue.getQueueId());
    return true;
  }

  private void fileSubmission(SubmissionParentResource<OptOutSubmissionDataResource> metadata, String accountId)
      throws ServiceException {
    OptOutSubmissionDataResource data = metadata.getSubmission().getData();
    String filename = data.optOutPdfFilename();
    CrmAccountAnnotationResource note = new CrmAccountAnnotationResource();
    note.setEntityId(accountId);
    note.setSubject(FORM_LONG_NAME);
    note.setNotetext("Upload CHEFS Opt Out Form");
    note.setIsdocument(true);
    note.setFilename(filename);
    note.setDocumentbody(generatePdf(metadata, filename));
    crmDao.uploadFileToNote(note);
  }

  protected String generatePdf(SubmissionParentResource<OptOutSubmissionDataResource> metadata, String filename)
      throws ServiceException {
    try (InputStream pdf = ServiceFactory.getCdogsService().renderOptOutForm(metadata, filename)) {
      return Base64.getEncoder().encodeToString(IOUtils.toByteArray(pdf));
    } catch (IOException e) {
      throw new ServiceException(e);
    }
  }

  @Override
  public boolean checkEnvironment(SubmissionParentResource<? extends ChefsSubmissionDataResource> metadata)
      throws ServiceException {
    if (Boolean.TRUE.equals(metadata.getDraft()) || Boolean.TRUE.equals(metadata.getDeleted())
        || !configUtil.getBoolean(ConfigurationKeys.CHEFS_OPT_OUT_ENABLED)) return false;
    // The supplied schema has no Admin Use section. An explicit per-environment
    // activation setting chooses the consumer for this external form (DEV/DLVR share CHEFS).
    ChefsSubmissionDataResource data = metadata.getSubmission().getData();
    if (ChefsConstants.USER_TYPE_IDIR.equals(formUserType) && !hasAdminValues(data)) return true;
    return super.checkEnvironment(metadata);
  }

  @Override
  protected ChefsSubmissionProcessData handleAdminSection(String guid,
      ChefsSubmissionDataResource data, ChefsSubmission record) throws ServiceException {
    if (ChefsConstants.USER_TYPE_IDIR.equals(formUserType) && !hasAdminValues(data)) {
      data.setOrigin(FIELD_VALUE_ORIGIN_EXTERNAL);
      data.setExternalMethod(FIELD_VALUE_METHOD_CHEFS_FORM);
      data.setEnvironment(configUtil.getValue(ConfigurationKeys.ENVIRONMENT_NAME));
    }
    return super.handleAdminSection(guid, data, record);
  }

  private boolean hasAdminValues(ChefsSubmissionDataResource data) {
    return nonBlank(data.getOrigin()) || nonBlank(data.getInternalMethod())
        || nonBlank(data.getExternalMethod()) || nonBlank(data.getEnvironment());
  }

  private boolean nonBlank(String value) {
    return value != null && !value.trim().isEmpty();
  }

  protected Client readClient(Integer pin) throws ServiceException {
    if (pin == null) return null;
    try {
      return readDAO.readClient(pin);
    } catch (Exception e) {
      throw new ServiceException(e);
    }
  }

  private CrmTaskResource recordValidationFailure(ChefsSubmission record, CrmAccountResource account,
      OptOutSubmissionDataResource data, List<String> errors, String status) throws ServiceException {
    CrmTaskResource task = crmDao.getValidationErrorBySubmissionGuid(data.getSubmissionGuid());
    if (task == null || Integer.valueOf(CrmConstants.TASK_STATE_CODE_COMPLETED).equals(task.getStateCode())) {
      CrmValidationErrorResource error = new CrmValidationErrorResource();
      error.setAccountIdParameter(account == null ? null : account.getAccountid());
      error.setSubject(String.format("%s %s %s", data.getYear(), FORM_SHORT_NAME, data.getParticipantPin()));
      error.setDescription(String.join("\n", errors));
      error.setCr4dd_origin(data.getOrigin());
      error.setCr4dd_method(getMethod(data));
      error.setCr4dd_chefsurl(configUtil.getValue(ConfigurationKeys.CHEFS_UI_URL)
          + ChefsConstants.URL_VIEW_CHEFS_SUBMISSION_FORM + data.getSubmissionGuid());
      task = crmDao.createValidationErrorTask(error, getValidationQueueId());
    }
    record.setSubmissionStatusCode(status);
    record.setValidationTaskGuid(task.getActivityId());
    createOrUpdateSubmission(record);
    return task;
  }

  @Override
  protected String getSystemErrorQueueId() throws ServiceException {
    return getValidationQueueId();
  }

  @Override
  protected String getValidationQueueId() throws ServiceException {
    if (validationQueueId == null) {
      String queueName = configUtil.getValue(ConfigurationKeys.CRM_QUEUES_OPT_OUT_VALIDATION);
      if (queueName == null || queueName.trim().isEmpty()) throw new ServiceException("Opt Out validation queue is not configured.");
      CrmQueueResource queue = crmDao.getQueueByName(queueName);
      if (queue == null) throw new ServiceException("Opt Out validation queue was not found.");
      validationQueueId = queue.getQueueId();
    }
    return validationQueueId;
  }
}
