package ca.bc.gov.farms.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

/**
 * Checks which signed tokens the configured JWT decoder accepts. Uses the real application.yaml and auto-configuration,
 * with a local stand-in for the Entra issuer. No database is needed.
 */
@SpringBootTest(classes = TokenValidationTest.App.class, properties = { "TENANT_ID=test-tenant",
        "CLIENT_ID=farms-client-id" })
@AutoConfigureMockMvc
class TokenValidationTest {

    private static final RSAKey KEY = generateKey();
    private static final HttpServer ISSUER_SERVER = startIssuer();
    private static final String ISSUER = "http://127.0.0.1:" + ISSUER_SERVER.getAddress().getPort() + "/";

    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = DataSourceAutoConfiguration.class)
    @Import({ ProbeController.class, AllowedCallerValidator.class })
    static class App {
    }

    @RestController
    static class ProbeController {
        @GetMapping("/probe")
        String probe() {
            return "ok";
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void issuer(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> ISSUER);
    }

    @AfterAll
    static void stopIssuer() {
        ISSUER_SERVER.stop(0);
    }

    @Test
    void acceptsTokenForClientId() throws Exception {
        call(token(ISSUER, "farms-client-id")).andExpect(status().isOk());
    }

    @Test
    void acceptsTokenForAppIdUri() throws Exception {
        call(token(ISSUER, "api://farms-client-id")).andExpect(status().isOk());
    }

    @Test
    void rejectsTokenFromAnotherIssuer() throws Exception {
        call(token("https://other.example.com/", "farms-client-id")).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsTokenForAnotherApplication() throws Exception {
        call(token(ISSUER, "api://some-other-application")).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsTokenIssuedToAnotherApplication() throws Exception {
        call(token(ISSUER, "api://farms-client-id", "some-other-client-id")).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsTokenWithoutCallingApplication() throws Exception {
        call(token(ISSUER, "api://farms-client-id", null)).andExpect(status().isUnauthorized());
    }

    private org.springframework.test.web.servlet.ResultActions call(String token) throws Exception {
        return mockMvc.perform(get("/probe").header("Authorization", "Bearer " + token));
    }

    private static String token(String issuer, String audience) throws JOSEException {
        return token(issuer, audience, "farms-client-id");
    }

    private static String token(String issuer, String audience, String appId) throws JOSEException {
        Instant now = Instant.now();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
                new JWTClaimsSet.Builder()
                        .issuer(issuer)
                        .audience(audience)
                        .subject("test-user")
                        .claim("appid", appId)
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plusSeconds(300)))
                        .build());
        jwt.sign(new RSASSASigner(KEY));
        return jwt.serialize();
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("test-key").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer startIssuer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            serve(server, "/.well-known/openid-configuration",
                    "{\"issuer\":\"" + base + "\",\"jwks_uri\":\"" + base + "keys\"}");
            serve(server, "/keys", new JWKSet(KEY.toPublicJWK()).toString());
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void serve(HttpServer server, String path, String json) {
        server.createContext(path, exchange -> {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
    }
}
