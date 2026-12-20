package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.security.SecretBinding;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import org.springframework.jdbc.core.JdbcTemplate;

/** Login provider rows that a test writes with SQL, for a row that refers to a provider. */
public final class LoginProviderRows {

    // The key of the test profile, which application-test.yml sets.
    private static final SystemSecrets SECRETS = TestSystemSecrets.systemSecrets(TestSystemSecrets.DEFAULT_KEY);

    private LoginProviderRows() {}

    /**
     * Inserts a disabled OIDC provider. The server seals every stored secret, and a key rotation reads every row of
     * the shared database, so the client secret is sealed too.
     */
    public static void insertDisabled(JdbcTemplate jdbc, String registrationId) {
        jdbc.update(
                """
                INSERT INTO login_provider(registration_id, type, display_name, base_url, client_id,
                                           client_secret, scopes, enabled, seeded_from_env)
                VALUES (?, 'OIDC', 'Test provider', ?, 'test-client', ?, 'openid', false, false)
                """,
                registrationId,
                "https://example.invalid/" + registrationId,
                SECRETS.sealText("unused", SecretBinding.of("login_provider.client_secret", registrationId)));
    }
}
