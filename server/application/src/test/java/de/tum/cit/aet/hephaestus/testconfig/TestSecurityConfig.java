package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.SecurityConfig;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

@TestConfiguration
@Import(SecurityConfig.class)
@Profile("test")
public class TestSecurityConfig {

    public static final String IMPERSONATION_TOKEN = "mock-jwt-token-for-impersonation";

    public static final String NUMERIC_SUBJECT_TOKEN = "mock-jwt-token-for-numeric-user";
    private static final String IMPERSONATION_JTI = "11111111-1111-1111-1111-111111111111";
    private static final String NUMERIC_JTI = "22222222-2222-2222-2222-222222222222";

    /** Mock sessions are recent unless the token names a stale sign-in. StepUpGateIntegrationTest covers the real
     * issuer and decoder. Named fixtures must be linked during setup. Decoding is read-only. */
    @Bean
    @Primary
    public JwtDecoder mockJwtDecoder(
            ProviderUserRepository users, IdentityProviderRepository providers, IdentityRepository identities) {
        return token -> {
            // RFC 8693 act marks impersonation; logout also requires a valid jti.
            if (IMPERSONATION_TOKEN.equals(token)) {
                return Jwt.withTokenValue(token)
                        .header("alg", "ES256")
                        .header("typ", "JWT")
                        .claim("sub", "1")
                        .claim("iss", "https://test-issuer")
                        .claim("aud", "test-audience")
                        .claim("jti", IMPERSONATION_JTI)
                        .claim("roles", Arrays.asList("app_admin"))
                        .claim("act", Map.of("sub", "2"))
                        .claim("auth_time", Instant.now().getEpochSecond())
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(3600))
                        .build();
            }

            if (NUMERIC_SUBJECT_TOKEN.equals(token)) {
                return Jwt.withTokenValue(token)
                        .header("alg", "ES256")
                        .header("typ", "JWT")
                        .claim("sub", "1")
                        .claim("iss", "https://test-issuer")
                        .claim("aud", "test-audience")
                        .claim("jti", NUMERIC_JTI)
                        .claim("auth_time", Instant.now().getEpochSecond())
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(3600))
                        .build();
            }

            if (token.startsWith("mock-jwt-user-sub-")) {
                return numericSubject(token, token.substring("mock-jwt-user-sub-".length()));
            }
            // Dynamic numeric-subject token: "mock-jwt-sub-<accountId>" decodes to that exact `sub`,
            // so a test can authenticate AS a specific (DB-assigned) Account id — required since the
            // native-auth migration keys currentAccountId() on a numeric JWT sub (ADR 0017). Carries
            // app_admin so it also reaches instance-admin endpoints.
            if (token.startsWith("mock-jwt-verified-admin-")) {
                Jwt admin = numericSubject(token, token.substring("mock-jwt-verified-admin-".length()), "app_admin");
                return Jwt.withTokenValue(token)
                        .headers(headers -> headers.putAll(admin.getHeaders()))
                        .claims(claims -> claims.putAll(admin.getClaims()))
                        .claim("passkey_time", Instant.now().getEpochSecond())
                        .build();
            }
            if (token.startsWith("mock-jwt-sub-")) {
                return numericSubject(token, token.substring("mock-jwt-sub-".length()), "app_admin");
            }
            // "mock-jwt-member-<accountId>": the same numeric subject without app_admin, for a test that
            // proves what a plain member can and cannot reach.
            if (token.startsWith("mock-jwt-member-")) {
                return numericSubject(token, token.substring("mock-jwt-member-".length()));
            }
            // "mock-jwt-installed-<accountId>": a member signed in through an installed client, which carries the
            // client session id as `sid` (a browser token has none).
            if (token.startsWith("mock-jwt-installed-")) {
                Jwt member = numericSubject(token, token.substring("mock-jwt-installed-".length()));
                return Jwt.withTokenValue(token)
                        .headers(headers -> headers.putAll(member.getHeaders()))
                        .claims(claims -> claims.putAll(member.getClaims()))
                        .claim(
                                "sid",
                                UUID.nameUUIDFromBytes(("sid-" + token).getBytes(StandardCharsets.UTF_8))
                                        .toString())
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(3600))
                        .build();
            }
            if (token.startsWith("mock-jwt-stale-member-")) {
                return numericSubject(token, token.substring("mock-jwt-stale-member-".length()), Instant.EPOCH);
            }
            if (token.startsWith("mock-jwt-stale-admin-")) {
                return numericSubject(
                        token, token.substring("mock-jwt-stale-admin-".length()), Instant.EPOCH, "app_admin");
            }
            if (token.startsWith("mock-jwt-stale-organization-admin-")) {
                return numericSubject(
                        token,
                        token.substring("mock-jwt-stale-organization-admin-".length()),
                        Instant.EPOCH,
                        "organization_admin");
            }
            // "mock-jwt-organization-admin-<accountId>": an administrator of the organization, who has no instance
            // role.
            if (token.startsWith("mock-jwt-organization-admin-")) {
                return numericSubject(
                        token, token.substring("mock-jwt-organization-admin-".length()), "organization_admin");
            }
            // "mock-jwt-admin-<accountId>": an instance administrator.
            if (token.startsWith("mock-jwt-admin-")) {
                return numericSubject(token, token.substring("mock-jwt-admin-".length()), "app_admin");
            }

            String username;
            String userId;
            String[] roles;

            if ("mock-jwt-token-for-mentor-user".equals(token)) {
                username = "mentor";
                userId = "mentor-user-id";
                roles = new String[] {};
            } else if ("mock-jwt-token-for-admin-user".equals(token)) {
                username = "admin";
                userId = "admin-user-id";
                roles = new String[] {"app_admin"};
            } else if ("mock-jwt-token-for-organization-admin-user".equals(token)) {
                username = "admin";
                userId = "admin-user-id";
                roles = new String[] {"organization_admin"};
            } else {
                // Any other token, "mock-jwt-token-for-test-user" included, is the default test user.
                username = "testuser";
                userId = "test-user-id";
                roles = new String[] {};
            }

            Map<String, Object> claims = new HashMap<>();
            claims.put(
                    "sub",
                    providers
                            .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                            .flatMap(provider ->
                                    users.findByLoginAndServerId(username, Objects.requireNonNull(provider.getId())))
                            .flatMap(actor -> identities.findActiveByProviderSubject(
                                    actor.getServerId(), actor.getNativeId().toString(), null))
                            .map(link -> Objects.requireNonNull(
                                            link.getAccount().getId())
                                    .toString())
                            .orElse(userId));
            claims.put("iss", "https://test-issuer");
            claims.put("aud", "test-audience");
            claims.put("jti", mockTokenId(token));

            claims.put("auth_time", Instant.now().getEpochSecond());

            if (roles.length > 0) {
                claims.put("roles", Arrays.asList(roles));
            }

            return Jwt.withTokenValue(token)
                    .header("alg", "HS256")
                    .header("typ", "JWT")
                    .claims(claimsMap -> claimsMap.putAll(claims))
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(3600))
                    .build();
        };
    }

    private static Jwt numericSubject(String token, String sub, String... roles) {
        return numericSubject(token, sub, Instant.now(), roles);
    }

    private static Jwt numericSubject(String token, String sub, Instant signedInAt, String... roles) {
        return Jwt.withTokenValue(token)
                .header("alg", "HS256")
                .header("typ", "JWT")
                .claim("sub", sub)
                .claim("iss", "https://test-issuer")
                .claim("aud", "test-audience")
                .claim("jti", mockTokenId(token))
                .claim("roles", Arrays.asList(roles))
                .claim("auth_time", signedInAt.getEpochSecond())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
    }

    private static String mockTokenId(String token) {
        return UUID.nameUUIDFromBytes(token.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
