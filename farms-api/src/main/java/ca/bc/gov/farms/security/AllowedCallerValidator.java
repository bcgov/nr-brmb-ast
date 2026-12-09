package ca.bc.gov.farms.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Accepts only tokens issued to the FARMS API's own client. Entra gives any application in the tenant a token for this
 * API, so a valid issuer and audience do not show that the caller is allowed to use it. Spring Boot adds this validator
 * to its JWT decoder.
 */
@Component
public class AllowedCallerValidator implements OAuth2TokenValidator<Jwt> {

    private final String clientId;

    public AllowedCallerValidator(@Value("${CLIENT_ID:}") String clientId) {
        this.clientId = clientId;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt token) {
        // appid is the calling application in the v1.0 tokens issued by sts.windows.net.
        if (StringUtils.hasText(clientId) && clientId.equals(token.getClaimAsString("appid"))) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(
                new OAuth2Error("invalid_token", "The calling application is not allowed to use this API", null));
    }
}
