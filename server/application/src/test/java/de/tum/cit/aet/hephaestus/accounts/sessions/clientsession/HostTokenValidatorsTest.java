package de.tum.cit.aet.hephaestus.accounts.sessions.clientsession;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

/** What the host chain's decoder requires of a token beyond its signature (ADR 0175 rule 1), case table A6 and A3. */
class HostTokenValidatorsTest extends BaseUnitTest {

    private final AuthProperties properties = AuthPropertiesFixture.defaults();

    @Test
    void shouldAcceptATokenWithTheHostAudienceScopesAndASessionAndNoRoles() {
        assertThat(validate(token(HostTokenValidators.audience(properties), true, true, false)))
                .isTrue();
    }

    @Test
    void shouldRefuseATokenOfTheWebAppOrOfTheMcpAudience() {
        assertThat(validate(token(properties.audience(), true, true, false))).isFalse();
        assertThat(validate(token("https://hephaestus.build/mcp", true, true, false)))
                .isFalse();
        assertThat(validate(token(HostTokenValidators.audience(properties) + "-other", true, true, false)))
                .isFalse();
    }

    @Test
    void shouldRefuseAHostTokenWithRolesWithoutScopesOrWithoutASession() {
        String audience = HostTokenValidators.audience(properties);

        assertThat(validate(token(audience, true, true, true))).isFalse();
        assertThat(validate(token(audience, false, true, false))).isFalse();
        assertThat(validate(token(audience, true, false, false))).isFalse();
    }

    @Test
    void shouldNameTheHostAudienceByTheWebAudienceWithASuffix() {
        assertThat(HostTokenValidators.audience(properties)).isEqualTo(properties.audience() + "-host");
    }

    private boolean validate(Jwt jwt) {
        return !HostTokenValidators.hostAudience(properties).validate(jwt).hasErrors();
    }

    private static Jwt token(String audience, boolean scope, boolean session, boolean roles) {
        Instant now = Instant.now();
        Jwt.Builder builder = Jwt.withTokenValue("t")
                .header("alg", "ES256")
                .subject("1")
                .audience(List.of(audience))
                .issuedAt(now)
                .expiresAt(now.plus(Duration.ofMinutes(5)));
        if (scope) builder.claim("scope", "host:submit");
        if (session) builder.claim("sid", UUID.randomUUID().toString());
        if (roles) builder.claim("roles", List.of("app_admin"));
        return builder.build();
    }
}
