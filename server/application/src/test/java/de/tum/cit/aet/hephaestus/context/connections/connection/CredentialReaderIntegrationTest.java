package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The record of an unreadable credential, against the real statements and row locks. */
class CredentialReaderIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String OTHER_KEY = "fedcba9876543210fedcba9876543210";
    private static final BearerToken TOKEN = new BearerToken("glpat-unreadable", null);

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private CredentialReader credentialReader;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private ConnectionStatus sources;

    @Autowired
    private CredentialBundleConverter credentialBundleConverter;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    /** Each call of this test binds the workspace that it names, as its request or job does. */
    @BeforeEach
    void bindEachCall() {
        connectionRepository = fixtureSql.asWorkspaceCaller(connectionRepository);
        credentialReader = fixtureSql.asWorkspaceCaller(credentialReader);
        connectionService = fixtureSql.asWorkspaceCaller(connectionService);
        sources = fixtureSql.asWorkspaceCaller(sources);
    }

    @Test
    void shouldRecordTheCiphertextItCannotReadAndClearItWhenItReadsAgain() {
        ProviderUser owner = persistUser("reader-owner-" + System.nanoTime());
        Workspace workspace =
                createWorkspace("reader-ws-" + System.nanoTime(), "Reader Test", "reader-org", AccountType.ORG, owner);
        Connection connection = writtenUnderAnotherKey(workspace);
        long version = connection.getVersion();

        assertThatThrownBy(() -> credentialReader.credentialsOf(connection))
                .isInstanceOf(CredentialUnreadableException.class);

        Connection marked = awaitMark(connection.getId());
        assertThat(marked.getCredentialsReencryptionFailedAt()).isNotNull();
        assertThat(marked.getVersion()).isEqualTo(version + 1);

        Integer cleared = transactionTemplate.execute(__ -> connectionRepository.markCredentialsReadable(
                marked.getId(), workspace.getId(), Objects.requireNonNull(marked.getCredentialsEncrypted())));
        assertThat(cleared).isEqualTo(1);
        assertThat(connectionRepository.findById(marked.getId()).orElseThrow().getCredentialsReencryptionFailedAt())
                .isNull();
    }

    @Test
    void shouldSkipARowAnotherTransactionHoldsLockedInsteadOfWaiting() throws InterruptedException {
        ProviderUser owner = persistUser("reader-owner-" + System.nanoTime());
        Workspace workspace =
                createWorkspace("reader-ws-" + System.nanoTime(), "Reader Test", "reader-org", AccountType.ORG, owner);
        Connection connection = writtenUnderAnotherKey(workspace);
        long id = connection.getId();
        long workspaceId = workspace.getId();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(OrganizationJobs.capture(() -> transactionTemplate.executeWithoutResult(__ -> {
            connectionRepository.acquireLifecycleLock(id, workspaceId);
            locked.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        })));
        holder.start();
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        try {
            long started = System.nanoTime();
            Integer marked = transactionTemplate.execute(__ -> connectionRepository.markCredentialsUnreadable(
                    id, workspaceId, Objects.requireNonNull(connection.getCredentialsEncrypted()), Instant.now()));
            assertThat(marked).isZero();
            // The holder keeps the lock for ten seconds; a mark that waited for it would not be back yet.
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        } finally {
            release.countDown();
            holder.join(10_000);
        }
        assertThat(connectionRepository.findById(id).orElseThrow().getCredentialsReencryptionFailedAt())
                .isNull();
    }

    @Test
    void shouldCommitTheOuterReadWhenItSkipsAnUnreadableCredential() {
        ProviderUser owner = persistUser("reader-owner-" + System.nanoTime());
        Workspace unreadable =
                createWorkspace("reader-ws-" + System.nanoTime(), "Reader Test", "reader-org", AccountType.ORG, owner);
        Workspace healthy =
                createWorkspace("reader-ws-" + System.nanoTime(), "Reader Test", "reader-org", AccountType.ORG, owner);
        BearerToken healthyToken = new BearerToken("glpat-synthetic-healthy", null);
        activeGitLabConnection(unreadable, TOKEN, new CredentialBundleConverter(OTHER_KEY));
        activeGitLabConnection(healthy, healthyToken, credentialBundleConverter);
        TransactionTemplate readOnly =
                new TransactionTemplate(Objects.requireNonNull(transactionTemplate.getTransactionManager()));
        readOnly.setReadOnly(true);

        Optional<BearerToken> read = readOnly.execute(__ -> {
            assertThatThrownBy(
                            () -> connectionService.findActiveBearerToken(unreadable.getId(), IntegrationKind.GITLAB))
                    .isInstanceOf(CredentialUnreadableException.class);
            return connectionService.findActiveBearerToken(healthy.getId(), IntegrationKind.GITLAB);
        });

        assertThat(read).contains(healthyToken);
        assertThatThrownBy(() -> connectionService.findActiveBearerToken(unreadable.getId(), IntegrationKind.GITLAB))
                .isInstanceOf(CredentialUnreadableException.class);
    }

    @ParameterizedTest(name = "missing credential key: {0}")
    @ValueSource(booleans = {false, true})
    void shouldCommitTheCallersWriteAfterACredentialSnapshotCannotBeRead(boolean missingKey) {
        ProviderUser owner = persistUser("snapshot-owner-" + System.nanoTime());
        Workspace unreadable = createWorkspace(
                "snapshot-bad-" + System.nanoTime(), "Snapshot", "snapshot-org", AccountType.ORG, owner);
        Workspace healthy = createWorkspace(
                "snapshot-good-" + System.nanoTime(), "Snapshot", "snapshot-org", AccountType.ORG, owner);
        var writer = missingKey
                ? new CredentialBundleConverter(OTHER_KEY, Integer.MAX_VALUE, null, null)
                : new CredentialBundleConverter(OTHER_KEY);
        activeGitLabConnection(unreadable, TOKEN, writer);
        var healthyToken = new BearerToken("synthetic-snapshot-healthy", null);
        activeGitLabConnection(healthy, healthyToken, credentialBundleConverter);
        Class<? extends RuntimeException> expected =
                missingKey ? MissingCredentialKeyException.class : CredentialUnreadableException.class;
        Boolean snapshot = transactionTemplate.execute(status -> {
            assertThatThrownBy(() -> sources.hasToken(unreadable.getId(), IntegrationKind.GITLAB))
                    .isInstanceOf(expected);
            var current = connectionRepository
                    .findActive(healthy.getId(), IntegrationKind.GITLAB)
                    .orElseThrow();
            current.setDisplayName("Committed after credential failure");
            connectionRepository.saveAndFlush(current);
            return sources.hasToken(healthy.getId(), IntegrationKind.GITLAB);
        });
        assertThat(snapshot).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT display_name FROM connection WHERE workspace_id = ? AND kind = 'GITLAB' AND state = 'ACTIVE'",
                        String.class,
                        healthy.getId()))
                .isEqualTo("Committed after credential failure");
    }

    /** The record is written by the reader's own worker, so the row is read until it carries it. */
    private Connection awaitMark(long id) {
        Instant deadline = Instant.now().plusSeconds(5);
        while (true) {
            Connection row = connectionRepository.findById(id).orElseThrow();
            if (row.getCredentialsReencryptionFailedAt() != null
                    || Instant.now().isAfter(deadline)) {
                return row;
            }
            try {
                Thread.sleep(50); // NOPMD - poll interval of a bounded wait
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return row;
            }
        }
    }

    private Connection writtenUnderAnotherKey(Workspace workspace) {
        Connection connection = connectionRepository.save(
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(100L, null)));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setCredentials(TOKEN, new CredentialBundleConverter(OTHER_KEY));
        return connectionRepository.saveAndFlush(connection);
    }

    private void activeGitLabConnection(Workspace workspace, BearerToken token, CredentialBundleConverter converter) {
        Connection connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.com", 42L, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setCredentials(token, converter);
        connectionRepository.saveAndFlush(connection);
    }
}
