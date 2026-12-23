package ca.bc.gov.farms.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;

import ca.bc.gov.farms.data.entities.ImportVersionEntity;
import ca.bc.gov.farms.services.ImportCRAService;
import ca.bc.gov.farms.services.ImportService;

class CraImportControllerTest {
    private static final String EMAIL = "long.account.name.for.testing@example.com";
    private final ImportController controller = new ImportController();
    private final ImportService imports = mock(ImportService.class);
    private final ImportCRAService cra = mock(ImportCRAService.class);
    private final byte[] zip = {1, 2};

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(controller, "importService", imports);
        ReflectionTestUtils.setField(controller, "importCRAService", cra);
        ReflectionTestUtils.setField(controller, "apiClientId", "farms");
    }

    private Jwt.Builder token() {
        return Jwt.withTokenValue("test").header("alg", "test").audience(List.of("api://farms"));
    }

    @Test
    void usesDelegatedEmail() {
        verifyImport(token().claim("scp", "import").claim("email", EMAIL).build(), "other@example.com", EMAIL);
    }

    @Test
    void usesDelegatedAccountNameWhenEmailClaimIsMissing() {
        verifyImport(token().claim("scp", "import").claim("upn", EMAIL).build(), EMAIL);
    }

    @Test
    void rejectsMissingToken() {
        verifyForbidden(null, EMAIL);
    }

    @Test
    void rejectsMissingAudience() {
        verifyForbidden(Jwt.withTokenValue("test").header("alg", "test")
                .claim("scp", "import").claim("email", EMAIL).build(), null);
    }

    @Test
    void rejectsDelegatedTokenWithoutEmailOrAccountName() {
        verifyForbidden(token().claim("scp", "import").build(), EMAIL);
    }

    @Test
    void rejectsApplicationTokenWithoutTrustedSubmitter() {
        verifyForbidden(token().claim("appid", "workflow").claim("email", EMAIL).build(), null);
    }

    @Test
    void rejectsTokenForAnotherAudience() {
        verifyForbidden(token().audience(List.of("other")).claim("scp", "import").claim("email", EMAIL).build(), null);
    }

    @Test
    void rejectsImportWhenApiClientIdIsMissing() {
        ReflectionTestUtils.setField(controller, "apiClientId", "");
        verifyForbidden(token().audience(List.of("api://")).claim("scp", "import").claim("email", EMAIL).build(), null);
    }

    @Test
    void usesSubmittedEmailForConfiguredWorkflowPrincipal() {
        ReflectionTestUtils.setField(controller, "farmsApiServicePrincipalId", "workflow");
        verifyImport(token().claim("appid", "farms").claim("oid", "workflow").build(), EMAIL, EMAIL);
    }

    @Test
    void rejectsSubmittedEmailForAnotherPrincipal() {
        ReflectionTestUtils.setField(controller, "farmsApiServicePrincipalId", "workflow");
        verifyForbidden(token().claim("appid", "farms").claim("oid", "other").build(), EMAIL);
    }

    @Test
    void rejectsMultipleSubmitterAddressesFromWorkflow() {
        ReflectionTestUtils.setField(controller, "farmsApiServicePrincipalId", "workflow");
        verifyForbidden(token().claim("appid", "farms").claim("oid", "workflow").build(), EMAIL + ",other@example.com");
    }

    @Test
    void rejectsWorkflowAddressWithoutDomainSuffix() {
        ReflectionTestUtils.setField(controller, "farmsApiServicePrincipalId", "workflow");
        verifyForbidden(token().claim("appid", "farms").claim("oid", "workflow").build(), "uploader@example.");
    }

    private void verifyForbidden(Jwt jwt, String workflowSubmitter) {
        assertEquals(HttpStatus.FORBIDDEN, controller.importCRA("cra.zip", zip, jwt, workflowSubmitter).getStatusCode());
        verifyNoInteractions(imports, cra);
    }

    private void verifyImport(Jwt jwt, String expectedUser) {
        verifyImport(jwt, null, expectedUser);
    }

    private void verifyImport(Jwt jwt, String workflowSubmitter, String expectedUser) {
        when(imports.createImportVersion(eq("CRA"), any(), any(), eq("cra.zip"), eq(zip), eq(expectedUser)))
                .thenReturn(ImportVersionEntity.builder().importVersionId(42L).build());
        when(cra.importCSV(eq(42L), any(), eq(expectedUser))).thenReturn(true);
        assertEquals(HttpStatus.OK, controller.importCRA("cra.zip", zip, jwt, workflowSubmitter).getStatusCode());
        verify(cra).processImport(42L, expectedUser);
    }
}
