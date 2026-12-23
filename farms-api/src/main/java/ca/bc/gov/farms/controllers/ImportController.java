package ca.bc.gov.farms.controllers;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import ca.bc.gov.farms.common.controllers.CommonController;
import ca.bc.gov.farms.data.entities.ImportVersionEntity;
import ca.bc.gov.farms.services.ImportBPUService;
import ca.bc.gov.farms.services.ImportCRAService;
import ca.bc.gov.farms.services.ImportClassCodes;
import ca.bc.gov.farms.services.ImportFMVService;
import ca.bc.gov.farms.services.ImportIVPRService;
import ca.bc.gov.farms.services.ImportService;
import ca.bc.gov.farms.services.ImportStateCodes;
import lombok.extern.slf4j.Slf4j;

@RestController
@Slf4j
@RequestMapping(value = "/import")
public class ImportController extends CommonController {

    protected ImportController() {
        super(ImportController.class.getName());
    }

    @Autowired
    private ImportService importService;

    @Autowired
    private ImportBPUService importBPUService;

    @Autowired
    private ImportCRAService importCRAService;

    @Value("${CLIENT_ID:}")
    private String apiClientId;

    @Value("${FARMS_API_SERVICE_PRINCIPAL_ID:}")
    private String farmsApiServicePrincipalId;

    @Autowired
    private ImportFMVService importFMVService;

    @Autowired
    private ImportIVPRService importIVPRService;

    @PostMapping("/bpu/{fileName}")
    public ResponseEntity<Void> importBPU(
            @PathVariable String fileName,
            @RequestBody byte[] fileContent) {
        log.debug(" >> importBPU");

        try {
            // Call the service layer to handle the import
            ImportVersionEntity importVersionDto = importService.createImportVersion(
                    ImportClassCodes.BPU, ImportStateCodes.SCHEDULED_FOR_STAGING, ImportClassCodes.BPU_DESCRIPTION,
                    fileName, fileContent, "UserId");

            Long importVersionId = importVersionDto.getImportVersionId();
            InputStream inputStream = new ByteArrayInputStream(fileContent);
            String userId = "UserId";
            importBPUService.importCSV(importVersionId, inputStream, userId);

            importBPUService.processImport(importVersionId, userId);

            return ResponseEntity.ok().build();
        } catch (RuntimeException e) {
            log.error(" ### RuntimeException while importing BPU", e);
            return internalServerError();
        }
    }

    @PostMapping("/fmv/{fileName}")
    public ResponseEntity<Void> importFMV(
            @PathVariable String fileName,
            @RequestBody byte[] fileContent) {
        log.debug(" >> importFMV");

        try {
            // Call the service layer to handle the import
            ImportVersionEntity importVersionDto = importService.createImportVersion(
                    ImportClassCodes.FMV, ImportStateCodes.SCHEDULED_FOR_STAGING, ImportClassCodes.FMV_DESCRIPTION,
                    fileName, fileContent, "UserId");

            Long importVersionId = importVersionDto.getImportVersionId();
            InputStream inputStream = new ByteArrayInputStream(fileContent);
            String userId = "UserId";
            importFMVService.importCSV(importVersionId, inputStream, userId);

            importFMVService.processImport(importVersionId, userId);

            return ResponseEntity.ok().build();
        } catch (RuntimeException e) {
            log.error(" ### RuntimeException while importing FMV", e);
            return internalServerError();
        }
    }

    @PostMapping("/ivpr/{fileName}")
    public ResponseEntity<Void> importIVPR(
            @PathVariable String fileName,
            @RequestBody byte[] fileContent) {
        log.debug(" >> importIVPR");

        try {
            // Call the service layer to handle the import
            ImportVersionEntity importVersionDto = importService.createImportVersion(
                    ImportClassCodes.IVPR, ImportStateCodes.SCHEDULED_FOR_STAGING, ImportClassCodes.IVPR_DESCRIPTION,
                    fileName, fileContent, "UserId");

            Long importVersionId = importVersionDto.getImportVersionId();
            InputStream inputStream = new ByteArrayInputStream(fileContent);
            String userId = "UserId";
            importIVPRService.importCSV(importVersionId, inputStream, userId);

            importIVPRService.processImport(importVersionId, userId);

            return ResponseEntity.ok().build();
        } catch (RuntimeException e) {
            log.error(" ### RuntimeException while importing IVPR", e);
            return internalServerError();
        }
    }

    @PostMapping("/cra/{fileName}")
    public ResponseEntity<Void> importCRA(
            @PathVariable String fileName,
            @RequestBody byte[] fileContent,
            @AuthenticationPrincipal Jwt token,
            @RequestHeader(name = "X-Imported-By", required = false) String workflowSubmitter) {
        log.debug(" >> importCRA");

        // Use the same submitter for the job record and its staging and processing audit entries.
        String userId = craSubmitter(token, workflowSubmitter);
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        try {
            // Call the service layer to handle the import
            ImportVersionEntity importVersionDto = importService.createImportVersion(
                    ImportClassCodes.CRA, ImportStateCodes.SCHEDULED_FOR_STAGING, ImportClassCodes.CRA_DESCRIPTION,
                    fileName, fileContent, userId);

            Long importVersionId = importVersionDto.getImportVersionId();
            InputStream inputStream = new ByteArrayInputStream(fileContent);
            if (!importCRAService.importCSV(importVersionId, inputStream, userId)) {
                log.error("CRA staging failed for import version {}. See staging audit information for details.",
                        importVersionId);
                return internalServerError();
            }

            importCRAService.processImport(importVersionId, userId);

            return ResponseEntity.ok().build();
        } catch (RuntimeException e) {
            log.error(" ### RuntimeException while importing CRA", e);
            return internalServerError();
        }
    }

    private String craSubmitter(Jwt token, String workflowSubmitter) {
        if (token == null) {
            log.info("CRA import submitter unavailable: no JWT principal");
            return null;
        }
        if (!StringUtils.hasText(apiClientId) || token.getAudience() == null
                || !(token.getAudience().contains(apiClientId) || token.getAudience().contains("api://" + apiClientId))) {
            log.info("CRA import submitter unavailable: FARMS API audience not verified");
            return null;
        }
        if (!StringUtils.hasText(token.getClaimAsString("scp"))) {
            // The app-only Power Automate connection forwards the SharePoint trigger's user email.
            // Trust the header only when the signed token matches the configured Entra application and principal.
            if (StringUtils.hasText(farmsApiServicePrincipalId)
                    && farmsApiServicePrincipalId.equals(token.getClaimAsString("oid"))
                    && apiClientId.equals(token.getClaimAsString("appid"))
                    && isSubmitterEmail(workflowSubmitter)) {
                return workflowSubmitter;
            }
            log.info("CRA import submitter unavailable: JWT has no delegated scopes");
            return null;
        }

        // Delegated callers use their signed user claims and cannot override them with the header.
        String email = token.getClaimAsString("email");
        if (!StringUtils.hasText(email)) {
            email = token.getClaimAsString("upn");
        }
        if (isSubmitterEmail(email)) {
            return email;
        }
        log.info("CRA import submitter unavailable: no usable email or UPN claim (email claim present: {}, "
                + "UPN claim present: {}, unique_name claim present: {}, preferred_username claim present: {})",
                token.hasClaim("email"), token.hasClaim("upn"), token.hasClaim("unique_name"),
                token.hasClaim("preferred_username"));
        return null;
    }

    private boolean isSubmitterEmail(String email) {
        // Match the column width and accept only one address using linear scans.
        if (email == null || email.length() > 256) {
            return false;
        }

        int at = email.indexOf('@');
        if (at < 1 || email.indexOf('@', at + 1) >= 0) {
            return false;
        }
        int domainDot = email.indexOf('.', at + 2);
        if (domainDot < 0 || domainDot == email.length() - 1) {
            return false;
        }

        for (int index = 0; index < email.length(); index++) {
            char character = email.charAt(index);
            if (character == ',' || Character.isWhitespace(character) || Character.isISOControl(character)) {
                return false;
            }
        }
        return true;
    }
}
