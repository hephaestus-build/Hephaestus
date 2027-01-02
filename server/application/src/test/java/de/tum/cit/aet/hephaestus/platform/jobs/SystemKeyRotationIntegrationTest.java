package de.tum.cit.aet.hephaestus.platform.jobs;

import static de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets.systemSecrets;
import static de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets.systemSecretsWithPrior;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecretOwner;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The pass of a rotation whose active key is the shared test key and whose prior key is a second key. The rows of this
 * test start under the prior key, so the pass moves them to the key that every other test reads.
 */
class SystemKeyRotationIntegrationTest extends BaseIntegrationTest {

    private static final String ACTIVE_KEY = "test-encryption-key-32-bytes-aes";
    private static final String PRIOR_KEY = "fedcba9876543210fedcba9876543210";

    private final SystemSecrets priorKeyOnly = systemSecrets(PRIOR_KEY);
    private final SystemSecrets rotating = systemSecretsWithPrior(ACTIVE_KEY, PRIOR_KEY);

    @Autowired
    private List<SystemSecretOwner> owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SystemSecrets secrets;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LoginProviderRepository providers;

    @Autowired
    private GitProviderRegistry servers;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /** A rotation reads every stored secret, also one that another test left without a real seal. */
    @BeforeEach
    void emptyStores() {
        databaseTestUtils.cleanDatabase();
    }

    @UnboundEntryPoint
    @Test
    void shouldSealEveryValueWithTheActiveKeyAndChangeNothingOnASecondPass() {
        // The pass reads the apps of every organization, and the fixtures of other tests store apps without a sealed
        // key.
        databaseTestUtils.cleanDatabase();
        var connection = LlmCatalogTestFixtures.connection("rotation-" + UUID.randomUUID());
        connection.replaceApiKey("provider-key", priorKeyOnly);
        long connectionId = connections.saveAndFlush(connection).getId();
        var provider = provider("rotation-" + UUID.randomUUID());
        provider.replaceClientSecret("client-secret", priorKeyOnly);
        long serverId = fixtureSql.asCaller(providers).saveAndFlush(provider).getId();
        try {
            assertRotation(connectionId, serverId);
        } finally {
            // Other test contexts know only the active key, so no row of this test outlives it.
            connections.deleteById(connectionId);
            deleteProvider(serverId);
        }
    }

    private void assertRotation(long connectionId, long serverId) {
        rotate();

        String apiKey = apiKey(connectionId);
        String clientSecret = clientSecret(serverId);
        assertThat(secrets.isSealedWithActiveKey(apiKey)).isTrue();
        assertThat(secrets.isSealedWithActiveKey(clientSecret)).isTrue();
        assertThat(connections.findById(connectionId).orElseThrow().apiKey(secrets))
                .isEqualTo("provider-key");
        assertThat(fixtureSql
                        .asCaller(providers)
                        .findById(serverId)
                        .orElseThrow()
                        .clientSecret(secrets))
                .isEqualTo("client-secret");

        rotate();

        assertThat(apiKey(connectionId)).isEqualTo(apiKey);
        assertThat(clientSecret(serverId)).isEqualTo(clientSecret);
    }

    @Test
    void shouldNotOpenAClientSecretCopiedToAnotherProvider() {
        var source = provider("source-" + UUID.randomUUID());
        source.replaceClientSecret("source-secret", secrets);
        long sourceId = providers.saveAndFlush(source).getId();
        var target = provider("target-" + UUID.randomUUID());
        target.replaceClientSecret("target-secret", secrets);
        long targetId = providers.saveAndFlush(target).getId();

        try {
            jdbc.update(
                    "UPDATE integration_app SET client_secret = ? WHERE id = (SELECT app_id FROM login_provider WHERE id = ?)",
                    clientSecret(sourceId),
                    targetId);

            var moved = providers.findById(targetId).orElseThrow();
            assertThatThrownBy(() -> moved.clientSecret(secrets)).isInstanceOf(EncryptionException.class);
        } finally {
            deleteProvider(sourceId);
            deleteProvider(targetId);
        }
    }

    private void deleteProvider(long serverId) {
        jdbc.update(
                "WITH removed AS (DELETE FROM login_provider WHERE id = ? RETURNING app_id) DELETE FROM integration_app WHERE id IN (SELECT app_id FROM removed)",
                serverId);
    }

    private void rotate() {
        var rotation = new SystemKeyRotation(owners, rotating);
        // The job enters each organization before its transaction. This call has no proxy that does it.
        fixtureSql.first().bind().run(() -> transactions.executeWithoutResult(status -> rotation.rotate()));
    }

    private String apiKey(long connectionId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT api_key FROM llm_connection WHERE id = ?", String.class, connectionId));
    }

    private String clientSecret(long serverId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT client_secret FROM integration_app WHERE id = (SELECT app_id FROM login_provider WHERE id = ?)",
                String.class,
                serverId));
    }

    private LoginProvider provider(String registrationId) {
        var provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(LoginProvider.ProviderType.GITLAB);
        provider.setDisplayName(registrationId);
        provider.setBaseUrl("https://" + registrationId + ".example.com");
        provider.setServerId(fixtureSql.asCaller(servers).resolveServerId("GITLAB", provider.getBaseUrl()));
        provider.setClientId("client-id");
        provider.setScopes("read_user");
        provider.setEnabled(false);
        return provider;
    }
}
