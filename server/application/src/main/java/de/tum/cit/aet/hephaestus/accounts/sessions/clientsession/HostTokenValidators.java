package de.tum.cit.aet.hephaestus.accounts.sessions.clientsession;

import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import java.util.List;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * What an access token must be to reach the editor-host API, beyond signature, issuer and revocation: the host
 * audience, a client session, scopes and no roles. The host audience is the web app's with a suffix, so a web-app
 * token never names it and a host token never names the web app's (ADR 0175 rule 1). The REST decoder refuses a host
 * token by its {@code scope} claim as well.
 */
final class HostTokenValidators {

    private HostTokenValidators() {}

    static String audience(AuthProperties properties) {
        return properties.audience() + "-host";
    }

    static OAuth2TokenValidator<Jwt> hostAudience(AuthProperties properties) {
        List<String> expected = List.of(audience(properties));
        return jwt -> {
            if (!expected.equals(jwt.getAudience())) {
                return invalid("the token is not for the editor-host API");
            }
            if (jwt.hasClaim("roles") || !jwt.hasClaim("scope") || !jwt.hasClaim("sid")) {
                return invalid("an editor-host token belongs to a client session and carries scopes, not roles");
            }
            return OAuth2TokenValidatorResult.success();
        };
    }

    private static OAuth2TokenValidatorResult invalid(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
