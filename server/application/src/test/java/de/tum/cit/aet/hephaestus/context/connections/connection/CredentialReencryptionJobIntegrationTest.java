package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.CredentialToRotate;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.EncryptionContext;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.security.SecurityProperties;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TwoOrganizations;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

class CredentialReencryptionJobIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String OLD_KEY = "0123456789abcdef0123456789abcdef";
    private static final String NEW_KEY = "ABCDEFabcdef0123ABCDEFabcdef0123";
    private static final BearerToken TOKEN = new BearerToken("glpat-rotate-me", null);
    private static final Instant QUARANTINED_AT = Instant.parse("2026-09-03T12:00:00Z");

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @UnboundEntryPoint
    @Test
    void shouldCommitHealthyRowsAndExcludeCorruptRowsFromLaterBatches() {
        ProviderUser owner = persistUser("rotation-owner-" + System.nanoTime());
        Workspace workspace = createWorkspace(
                "rotation-ws-" + System.nanoTime(), "Rotation Test", "rotation-org", AccountType.ORG, owner);
        CredentialBundleConverter oldConverter = new CredentialBundleConverter(OLD_KEY);

        Connection corrupt = save(connection(workspace, 101L));
        corrupt.setCredentials(TOKEN, oldConverter);
        byte[] corrupted =
                Objects.requireNonNull(corrupt.getCredentialsEncrypted()).clone();
        corrupted[corrupted.length - 1] ^= 1;
        ReflectionTestUtils.setField(corrupt, "credentialsEncrypted", corrupted);
        corrupt = save(corrupt);
        Connection healthy = save(connection(workspace, 102L));
        healthy.setCredentials(TOKEN, oldConverter);
        healthy = save(healthy);

        job().rotateBatch();

        Connection persistedCorrupt = stored(corrupt);
        Connection persistedHealthy = stored(healthy);
        assertThat(persistedCorrupt.getCredentialsEncrypted()).isEqualTo(corrupted);
        assertThat(persistedCorrupt.getCredentialsKeyVersion()).isEqualTo(1);
        assertThat(persistedCorrupt.getCredentialsReencryptionFailedAt()).isEqualTo(QUARANTINED_AT);
        assertThat(persistedHealthy.getCredentialsKeyVersion()).isEqualTo(2);

        Connection pending = save(connection(workspace, 103L));
        pending.setCredentials(TOKEN, oldConverter);
        pending = save(pending);
        var remaining = fixtureSql.read(rows -> connectionRepository.lockCredentialRotationBatch(2, 25));
        assertThat(remaining)
                .extracting(CredentialToRotate::getId)
                .contains(pending.getId())
                .doesNotContain(corrupt.getId());
    }

    /** Its credential must move to the new key too: after the replacement, nobody has the old key. */
    @UnboundEntryPoint
    @Test
    void shouldReEncryptTheCredentialOfAConnectionWhoseSettingsCannotBeRead() {
        Workspace workspace = createWorkspace(
                "rotation-unreadable-" + System.nanoTime(),
                "Rotation Test",
                "rotation-org",
                AccountType.ORG,
                persistUser("rotation-unreadable-" + System.nanoTime()));
        var oldConverter = new CredentialBundleConverter(OLD_KEY);
        Connection healthy = connection(workspace, 104L);
        healthy.setCredentials(TOKEN, oldConverter);
        healthy = save(healthy);
        long unreadable = fixtureSql
                .first()
                .bind()
                .call(() -> ConnectionFixtures.storeUnreadable(
                        jdbc, connectionRepository, workspace.getId(), QUARANTINED_AT));
        try {
            var context = EncryptionContext.forConnectionCredentials(workspace.getId(), "RETIRED", "unreadable");
            fixtureRows.update(
                    "UPDATE connection SET credentials_encrypted = ?, credentials_key_version = 1"
                            + " WHERE workspace_id = ? AND id = ?",
                    oldConverter.encrypt(TOKEN, context),
                    workspace.getId(),
                    unreadable);

            job().rotateBatch();

            byte[] rotated = fixtureRows.queryForObject(
                    "SELECT credentials_encrypted FROM connection"
                            + " WHERE workspace_id = ? AND id = ? AND credentials_key_version = 2",
                    byte[].class,
                    workspace.getId(),
                    unreadable);
            assertThat(new CredentialBundleConverter(NEW_KEY, 2, null, null)
                            .decrypt(Objects.requireNonNull(rotated), context, 2))
                    .isEqualTo(TOKEN);
            assertThat(stored(healthy).getCredentialsKeyVersion()).isEqualTo(2);
            // Otherwise the next run takes the same rows again and never reaches the others.
            var next = fixtureSql.read(rows -> connectionRepository.lockCredentialRotationBatch(2, 25));
            assertThat(next).extracting(CredentialToRotate::getId).doesNotContain(healthy.getId(), unreadable);
        } finally {
            ConnectionFixtures.deleteUnreadable(jdbc, workspace.getId());
        }
    }

    private Connection save(Connection connection) {
        return fixtureSql.read(rows -> connectionRepository.saveAndFlush(connection));
    }

    private Connection stored(Connection connection) {
        return fixtureSql.read(
                rows -> connectionRepository.findById(connection.getId()).orElseThrow());
    }

    /** The job as Spring runs it: in each organization, and there in a transaction. */
    private CredentialReencryptionJob job() {
        var transactional = new ProxyFactory(new CredentialReencryptionJob(
                connectionRepository,
                new CredentialBundleConverter(NEW_KEY, 2, OLD_KEY, 1),
                new SecurityProperties(null, NEW_KEY, 2, OLD_KEY, 1, true, 25, null, false),
                Clock.fixed(QUARANTINED_AT, ZoneOffset.UTC),
                new SimpleMeterRegistry()));
        transactional.setProxyTargetClass(true);
        transactional.addAdvice(new TransactionInterceptor(
                (TransactionManager) transactionManager, new AnnotationTransactionAttributeSource()));
        return TwoOrganizations.visitedBy((CredentialReencryptionJob) transactional.getProxy(), fixtureSql.first());
    }

    private static Connection connection(Workspace workspace, long installationId) {
        return new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null));
    }
}
