package ca.bc.gov.farms.controllers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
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
        verifyImport(token().claim("scp", "import").claim("email", EMAIL).build(), EMAIL);
    }

    @Test
    void usesDelegatedAccountNameWhenEmailClaimIsMissing() {
        verifyImport(token().claim("scp", "import").claim("upn", EMAIL).build(), EMAIL);
    }

    @Test
    void existingApplicationTokenCanStillImport() {
        verifyImport(token().claim("appid", "workflow").claim("email", EMAIL).build(), "UserId");
    }

    @Test
    void ignoresEmailFromTokenForAnotherAudience() {
        verifyImport(token().audience(List.of("other")).claim("scp", "import").claim("email", EMAIL).build(), "UserId");
    }

    @Test
    void keepsExistingAttributionWhenApiClientIdIsMissing() {
        ReflectionTestUtils.setField(controller, "apiClientId", "");
        verifyImport(token().audience(List.of("api://")).claim("scp", "import").claim("email", EMAIL).build(), "UserId");
    }

    private void verifyImport(Jwt jwt, String expectedUser) {
        when(imports.createImportVersion(eq("CRA"), any(), any(), eq("cra.zip"), eq(zip), eq(expectedUser)))
                .thenReturn(ImportVersionEntity.builder().importVersionId(42L).build());
        when(cra.importCSV(eq(42L), any(), eq(expectedUser))).thenReturn(true);
        assertEquals(HttpStatus.OK, controller.importCRA("cra.zip", zip, jwt).getStatusCode());
        verify(cra).processImport(42L, expectedUser);
    }
}
