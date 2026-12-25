package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceCleanupAdminService;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceCleanupDispatcher;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationOwnerRepository;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.AppInstallationCredential;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.InstallationConnector;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.SyncStateConflictException;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRows;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLinkableConnections;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderResourceCleanup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@ResourceLock(
        value = "instance.public.address",
        mode = ResourceAccessMode.READ) // Hephaestus changes a provider only from its own address.
@ResourceLock(ConnectionFixtures.DUE_ERASURES)
class ConnectionDisconnectErasureIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ProviderResourceCleanupAdminService removalAdmin;

    private static final String BLOCK = "test_block_disconnect";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private CredentialBundleConverter credentialConverter;

    @Autowired
    private RepositoryToMonitorRepository repositoryToMonitorRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // A fixture changes the schema as its owner: the application role cannot.
    private final JdbcTemplate schemaOwner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private InstallationConnector connect;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionQuery connectionQuery;

    @Autowired
    private WorkspaceLinkableConnections linkableConnections;

    @Autowired
    private WorkspaceConnectionSummaries summaries;

    @Autowired
    private ConnectionCatalog catalog;

    @Autowired
    private WorkspaceProviderResourceCleanup beforePurge;

    @Autowired
    private ConnectionPurgeContributor purge;

    @Autowired
    private ConnectionDataSweeper sweeper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectProvider<ConnectionProviderResourceCleanup> removals;

    @Autowired
    private ConnectionStrategies strategies;

    @Autowired
    private ProviderResourceOperationRepository operationRows;

    @Autowired
    private ProviderResourceOperationOwnerRepository operationReferences;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceSummaryQuery workspaceQueries;

    @Autowired
    private SyncJobService jobs;

    private User instanceAdmin;
    private Workspace workspace;
    private Connection connection;

    @BeforeEach
    void setUp() {
        String suffix = Long.toString(System.nanoTime());
        User owner = persistUser("disconnect-erase-owner-" + suffix);
        workspace = createWorkspace(
                "disconnect-erase-" + suffix, "Disconnect Erase", "erase-org-" + suffix, AccountType.ORG, owner);
        instanceAdmin = persistUser("admin");
        ensureAdminMembership(workspace);
        connection = activeGitHubConnection(workspace);
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNativeId(1L);
        monitor.setNameWithOwner(workspace.getAccountLogin() + "/disconnect-erase");
        monitor.setWorkspace(workspace);
        repositoryToMonitorRepository.save(monitor);
    }

    @AfterEach
    void dropBlockers() {
        ConnectionFixtures.deleteUnreadable(jdbcTemplate, workspace.getId());
        schemaOwner.execute("DROP TRIGGER IF EXISTS " + BLOCK + " ON connection");
        schemaOwner.execute("DROP TRIGGER IF EXISTS " + BLOCK + " ON repository_to_monitor");
        schemaOwner.execute("DROP TRIGGER IF EXISTS " + BLOCK + " ON connection_audit");
        schemaOwner.execute("DROP FUNCTION IF EXISTS " + BLOCK + "()");
    }

    @Test
    @WithAdminUser
    void shouldDisconnectTheConnectionThatTheAdminRead() {
        disconnectRequest(connection, etag()).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
    }

    /** The page of another admin still shows the state before a reconnect, and its disconnect would erase the new copy. */
    @Test
    @WithAdminUser
    void shouldKeepAConnectionWhoseStateChangedAfterTheAdminReadIt() {
        String read = etag();
        jdbcTemplate.update(
                "UPDATE connection SET lifecycle_generation = lifecycle_generation + 2 WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                connection.getId());

        disconnectRequest(connection, read)
                .expectStatus()
                .isEqualTo(HttpStatus.PRECONDITION_FAILED)
                .expectBody(Void.class);

        assertConnectionUntouched();
    }

    /** The first look at a token can come while the page of the admin still says that the token stays. */
    @Test
    @WithAdminUser
    void shouldKeepAConnectionWhoseDisconnectWouldNowAlsoEndTheToken() {
        String suffix = Long.toString(System.nanoTime());
        workspace = createWorkspace(
                "disconnect-token-" + suffix,
                "Disconnect Token",
                "token-group-" + suffix,
                AccountType.ORG,
                persistUser("disconnect-token-owner-" + suffix));
        ensureAdminMembership(workspace);
        long group = System.nanoTime();
        String server = "https://gitlab-disconnect-answer.example.test";
        var gitlab = new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(server, group, null));
        gitlab.setCredentials(new BearerToken("glpat-" + UUID.randomUUID(), null), credentialConverter);
        ConnectionFixtures.reachState(gitlab, ConnectionState.ACTIVE);
        connection = connectionRepository.save(gitlab);
        var read = gitLabEntry();
        assertThat(Objects.requireNonNull(read.disconnectEffects()).atProvider())
                .containsExactly(ProviderStep.REVOKE_ACCESS_TOKEN);

        var checked = connectionRepository.findById(connection.getId()).orElseThrow();
        checked.setConfig(new GitLabConfig(server, group, new TokenMetadata(null, Instant.EPOCH, true)));
        connectionRepository.save(checked);

        disconnectRequest(connection, read.connectionEtag())
                .expectStatus()
                .isEqualTo(HttpStatus.PRECONDITION_FAILED)
                .expectBody(Void.class);

        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.ACTIVE);
        var now = gitLabEntry();
        assertThat(Objects.requireNonNull(now.disconnectEffects()).atProvider()).isEmpty();
        assertThat(now.connectionEtag()).isNotEqualTo(read.connectionEtag()).isEqualTo(etag());
    }

    private IntegrationCatalogEntryDTO gitLabEntry() {
        return catalog.catalog(workspace.getId()).stream()
                .filter(entry -> entry.kind() == IntegrationKind.GITLAB)
                .findFirst()
                .orElseThrow();
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            nullValues = "none",
            value = {"none | 428", "* | 412", "not-a-tag | 400"})
    @WithAdminUser
    void shouldKeepTheConnectionWhenTheRequestDoesNotNameWhatTheAdminRead(@Nullable String ifMatch, int status) {
        disconnectRequest(connection, ifMatch).expectStatus().isEqualTo(status).expectBody(Void.class);

        assertConnectionUntouched();
    }

    @Test
    @WithAdminUser
    void shouldNotFindAConnectionOfAnotherWorkspace() {
        String suffix = Long.toString(System.nanoTime());
        Workspace other = createWorkspace(
                "disconnect-other-" + suffix,
                "Disconnect Other",
                "other-org-" + suffix,
                AccountType.ORG,
                persistUser("disconnect-other-owner-" + suffix));
        Connection foreign = activeGitHubConnection(other);

        disconnectRequest(foreign, etag()).expectStatus().isNotFound().expectBody(Void.class);

        assertThat(connectionRepository.findById(foreign.getId()).orElseThrow().getState())
                .isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    @WithMentorUser
    void shouldRefuseAMemberWhoDisconnects() {
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.MEMBER);

        disconnectRequest(connection, "\"1\"").expectStatus().isForbidden().expectBody(Void.class);

        assertConnectionUntouched();
    }

    @Test
    @WithAdminUser
    void shouldEndAccessAndEraseLaterWhenAnOwnerOfTheDataFails() {
        createBlockFunction();
        schemaOwner.execute("CREATE TRIGGER "
                + BLOCK
                + " BEFORE DELETE ON repository_to_monitor FOR EACH ROW WHEN"
                + " (OLD.workspace_id = "
                + workspace.getId()
                + ") EXECUTE FUNCTION "
                + BLOCK
                + "()");

        disconnectRequest(connection, etag()).expectStatus().isNoContent().expectBody(Void.class);

        var ended = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(ended.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(ended.getEraseAfter()).as("the erasure stays due").isBeforeOrEqualTo(Instant.now());
        assertThat(ownedOperationCount())
                .as("the removal at the provider does not wait")
                .isOne();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .hasSize(1);
        assertThatThrownBy(() -> connect.toInstallation(
                        workspace.getId(),
                        1L,
                        System.nanoTime(),
                        workspace.getAccountLogin(),
                        UUID.randomUUID().toString()))
                .isInstanceOf(ConnectionDataKeptException.class);

        dropBlockers();
        sweeper.sweepNow();

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getEraseAfter())
                .isNull();
    }

    @Test
    @WithAdminUser
    void shouldLeaveProviderUntouchedWhenDisconnectFailsToCommit() {
        createBlockFunction();
        schemaOwner.execute("CREATE CONSTRAINT TRIGGER "
                + BLOCK
                + " AFTER INSERT ON connection_audit DEFERRABLE INITIALLY DEFERRED FOR EACH"
                + " ROW WHEN (NEW.connection_id = "
                + connection.getId()
                + ") EXECUTE FUNCTION "
                + BLOCK
                + "()");

        try (var requests = new LogCapture(ConnectionProviderResourceCleanup.class);
                var deletions = new LogCapture(ProviderResourceCleanupDispatcher.class)) {
            // The specification declares no answer for a fault, so this request goes without the comparison. The admin
            // then signs in with their own token, because a filter also turns the role's token into it.
            preparedDisconnect(webTestClient.mutate().filters(List::clear).build(), connection, etag())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + accountId(instanceAdmin)))
                    .exchange()
                    .expectStatus()
                    .is5xxServerError()
                    .expectBody(Void.class);

            assertThat(requests.messagesAtLeast(Level.WARN)).isEmpty();
            assertThat(deletions.messagesAtLeast(Level.WARN)).isEmpty();
        }

        assertConnectionUntouched();
        assertThat(ownedOperationCount()).isZero();
    }

    @Test
    void shouldRefuseTheSameInstallationWhileRemovalIsUnresolved() {
        disconnect();
        GitHubAppConfig old = (GitHubAppConfig) connection.getConfig();
        assertThatThrownBy(() -> connect.toInstallation(
                        workspace.getId(),
                        1L,
                        Objects.requireNonNull(old.installationId()),
                        workspace.getAccountLogin(),
                        UUID.randomUUID().toString()))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(ownedOperationCount()).isOne();
    }

    @Test
    void shouldNotRetargetTheOldRemovalWhenAFreshInstallationIsAdopted() {
        disconnect();
        var old = operationRows
                .findById(operationReferences
                        .findByWorkspaceIdAndConnectionId(workspace.getId(), connection.getId())
                        .getFirst()
                        .getOperation()
                        .getId())
                .orElseThrow()
                .resource();
        long freshInstallation = System.nanoTime();
        connect.toInstallation(
                workspace.getId(),
                1L,
                freshInstallation,
                workspace.getAccountLogin(),
                UUID.randomUUID().toString());
        Connection fresh = connectionRepository
                .findByProviderAccount(workspace.getId(), IntegrationKind.GITHUB, Long.toString(freshInstallation))
                .orElseThrow();
        assertThat(fresh.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(((GitHubAppConfig) fresh.getConfig()).installationId()).isEqualTo(freshInstallation);
        assertThat(operationRows
                        .findByIdentityHash(old.identity())
                        .orElseThrow()
                        .resource())
                .isEqualTo(old);
    }

    @Test
    void shouldEraseAnExpiredCredentialWithoutReleasingItsUnresolvedIdentity() {
        disconnect();
        jdbcTemplate.update(
                "UPDATE connection SET provider_resource_cleanup_requested_at = ? WHERE workspace_id = ? AND id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofHours(25))),
                workspace.getId(),
                connection.getId());
        expireCredentials();
        Connection erased = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(erased.getCredentialsEncrypted()).isNull();
        assertThat(ownedOperationCount()).isOne();
    }

    @Test
    void shouldEraseTheOtherExpiredCredentialsWhenOneConnectionCannotBeErased() {
        disconnect(connection);
        User otherOwner = persistUser("disconnect-erase-poisoned-" + System.nanoTime());
        Workspace other = createWorkspace(
                "disconnect-poisoned-" + System.nanoTime(),
                "Disconnect Poisoned",
                "poisoned-org-" + System.nanoTime(),
                AccountType.ORG,
                otherOwner);
        Connection poisoned = activeGitHubConnection(other);
        disconnect(poisoned);
        // The poisoned connection expired first, so the sweep reaches it before the healthy one.
        expireTeardownRequest(poisoned, Duration.ofHours(26));
        expireTeardownRequest(connection, Duration.ofHours(25));
        createBlockFunction();
        schemaOwner.execute("CREATE TRIGGER " + BLOCK + " BEFORE UPDATE ON connection FOR EACH ROW WHEN (OLD.id = "
                + poisoned.getId() + ") EXECUTE FUNCTION " + BLOCK + "()");

        expireCredentials();

        assertThat(connectionRepository.findById(poisoned.getId()).orElseThrow().getCredentialsEncrypted())
                .isNotNull();
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getCredentialsEncrypted())
                .isNull();
    }

    /** An older server reads a connection of a tool that a later one added. */
    @Test
    void shouldEraseTheOtherExpiredCredentialsWhenOneConnectionCannotBeRead() {
        disconnect();
        expireTeardownRequest(connection, Duration.ofHours(25));
        // It expired first, so the sweep reaches it before the other one.
        storeUnreadableConnection(Duration.ofHours(26));

        expireCredentials();

        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getCredentialsEncrypted())
                .isNull();
    }

    @Test
    void shouldConnectWhileAConnectionOfAnotherToolCannotBeRead() {
        disconnect();
        storeUnreadableConnection(Duration.ofHours(1));
        long installation = System.nanoTime();

        connect.toInstallation(
                workspace.getId(),
                1L,
                installation,
                workspace.getAccountLogin(),
                UUID.randomUUID().toString());

        assertThat(connectionRepository
                        .findByProviderAccount(workspace.getId(), IntegrationKind.GITHUB, Long.toString(installation))
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldStartAConnectAttemptWhileAConnectionOfAnotherToolCannotBeRead() {
        storeUnreadableConnection(Duration.ofHours(1));

        var attempt = new ConnectAttempts(connectionRepository)
                .start(workspace.getId(), IntegrationKind.GITHUB, Instant.now(), 1L);

        assertThat(attempt.connectionId()).isEqualTo(connection.getId());
    }

    @Test
    void shouldEraseTheDataOfAnEndedConnectionWhileOneOfAnotherToolCannotBeRead() {
        storeUnreadableConnection(Duration.ofHours(1));

        disconnect();

        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getEraseAfter())
                .isNull();
    }

    @Test
    void shouldAnswerForOneConnectionWhileOneOfAnotherToolCannotBeRead() {
        storeUnreadableConnection(Duration.ofHours(1));

        assertThat(connectionQuery.hasProblem(workspace.getId(), connection.getId()))
                .isFalse();
        assertThat(connectionQuery.removedAt(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        assertThat(connectionQuery.findErasureDate(workspace.getId(), connection.getId()))
                .isEmpty();
        assertThat(connectionQuery.findAppInstallationKeys(workspace.getId(), IntegrationKind.GITHUB))
                .containsExactly(connection.getProviderAccountId());
    }

    @Test
    void shouldListTheToolsThatAMemberCanLinkWhileAConnectionCannotBeRead() {
        storeUnreadableConnection(Duration.ofHours(1));

        assertThat(linkableConnections.of(workspace.getId())).isEmpty();
    }

    @Test
    void shouldRecognizeTheActiveSourceWhileAnActiveConnectionOfAnotherToolCannotBeRead() {
        storeActiveUnreadableConnection();

        assertThat(connectionQuery.hasActiveSourceInstance(
                        workspace.getId(), IdentityProviderType.GITHUB, "https://github.com"))
                .isTrue();
    }

    @Test
    void shouldListTheWorkspacesOfAMemberWhileAnActiveConnectionCannotBeRead() {
        storeActiveUnreadableConnection();

        assertThat(summaries.listings(List.of(workspace.getId())))
                .hasEntrySatisfying(
                        workspace.getId(),
                        listing -> assertThat(listing.providerHosts()).containsExactly("github.com"));
    }

    @Test
    void shouldShowTheIntegrationsWhileAConnectionCannotBeRead() {
        storeActiveUnreadableConnection();

        assertThat(catalog.catalog(workspace.getId()))
                .filteredOn(entry -> Objects.equals(entry.connectionId(), connection.getId()))
                .hasSize(1);
        assertThat(catalog.listForWorkspace(workspace.getId())).hasSize(1);
    }

    /** What it installed at the provider is not known here, so a server that has the tool removes it later. */
    @Test
    void shouldPurgeAWorkspaceWhoseActiveConnectionCannotBeRead() {
        long unreadable = storeActiveUnreadableConnection();
        jdbcTemplate.update(
                "UPDATE connection SET credentials_encrypted = '\\x01', credentials_key_version = 1"
                        + " WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                unreadable);

        beforePurge.removeBeforePurge(workspace.getId(), () -> true);
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> purge.deleteWorkspaceData(workspace.getId()));

        assertThat(jdbcTemplate.queryForMap(
                        "SELECT state, credentials_encrypted IS NULL AS released,"
                                + " provider_resource_cleanup_requested_at IS NOT NULL AS removal_requested"
                                + " FROM connection WHERE workspace_id = ? AND id = ?",
                        workspace.getId(),
                        unreadable))
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of("state", "DISCONNECTED", "released", true, "removal_requested", true));
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
    }

    @Test
    void shouldKeepOnlyTheUnrecordedRemovalsOfEndedConnectionsThatCannotBeRead() {
        long recorded = ConnectionFixtures.storeUnreadable(
                jdbcTemplate, connectionRepository, workspace.getId(), Instant.now());
        jdbcTemplate.update(
                "UPDATE connection SET provider_resource_cleanup_recorded_for_generation = lifecycle_generation"
                        + " WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                recorded);
        long unrecorded = ConnectionFixtures.storeUnreadable(
                jdbcTemplate, connectionRepository, workspace.getId(), Instant.now());

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> purge.deleteWorkspaceData(workspace.getId()));

        assertThat(jdbcTemplate.queryForList(
                        "SELECT id FROM connection WHERE workspace_id = ? AND kind = 'FIGMA'"
                                + " AND provider_resource_cleanup_requested_at IS NOT NULL",
                        Long.class,
                        workspace.getId()))
                .containsExactly(unrecorded);
    }

    /** An older server reconnects without clearing the date. */
    @Test
    void shouldIgnoreTheErasureDateOfAnActiveConnection() {
        jdbcTemplate.update(
                "UPDATE connection SET erase_after = ? WHERE workspace_id = ? AND id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofHours(1))),
                workspace.getId(),
                connection.getId());

        assertThatCode(() -> connectionLifecycle.requireNothingToErase(
                        workspace.getId(), IntegrationKind.GITHUB, connection.getProviderAccountId()))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldEraseLocallyAndRetainTheFenceWhenTheProviderCannotConfirmRemoval() {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> purge.deleteWorkspaceData(workspace.getId()));
        Connection erased = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(erased.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(erased.getCredentialsEncrypted()).isNull();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(ownedOperationCount()).isOne();
    }

    @Test
    void shouldNotRecreateAReleasedFenceOnAnOldWakeOrCredentialExpiry() {
        disconnect();
        var current = connectionRepository.findById(connection.getId()).orElseThrow();
        var ref = operationReferences
                .findByWorkspaceIdAndConnectionId(workspace.getId(), current.getId())
                .getFirst();
        var operation = operationRows.findById(ref.getOperation().getId()).orElseThrow();
        var actor = persistAccount("operation release " + UUID.randomUUID());
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Objects.requireNonNull(actor.getId()).toString(), new String[] {"app_admin"}, "operation-release"));
        removalAdmin.release(workspace.getId(), current.getId(), operation.getId(), true, operation.getIdentityHash());
        ConnectionProviderResourceCleanup expiry = Objects.requireNonNull(removals.getIfAvailable());
        expiry.on(new ConnectionProviderResourceCleanupRequested(current.getId(), workspace.getId()));
        assertThat(ownedOperationCount()).isZero();
        jdbcTemplate.update(
                "UPDATE connection SET provider_resource_cleanup_requested_at = ? WHERE workspace_id = ? AND id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofHours(25))),
                workspace.getId(),
                current.getId());
        expireCredentials();
        expiry.on(new ConnectionProviderResourceCleanupRequested(current.getId(), workspace.getId()));
        assertThat(ownedOperationCount()).isZero();
        assertThat(connectionRepository.findById(current.getId()).orElseThrow().getCredentialsEncrypted())
                .isNull();
    }

    /** The disconnect waits for the workspace behind a role change, so the role counts as it is afterwards. */
    @Test
    @WithMentorUser
    void shouldKeepTheConnectionWhenTheAdminLosesTheRoleWhileTheDisconnectWaits() throws Exception {
        User admin = persistUser("mentor");
        ensureMembership(workspace, admin, WorkspaceRole.ADMIN);
        var request = preparedDisconnect(webTestClient, connection, etag());
        var demotion = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbcTemplate,
                () -> MembershipRows.demote(jdbcTemplate, workspace.getId(), accountId(admin)));

        // A thread of the common pool keeps the test that first used it, and with it that test's person.
        var response = CompletableFuture.supplyAsync(request::exchange, Thread::startVirtualThread);
        demotion.commitAfter(response);

        response.get(20, TimeUnit.SECONDS).expectStatus().isForbidden().expectBody(Void.class);
        assertConnectionUntouched();
    }

    @Test
    void shouldStopASyncThatStartsWhileADisconnectWaitsForTheWorkspace() throws Exception {
        linkOrganization();
        var start = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbcTemplate,
                () -> assertThat(workspaceQueries.findStateForUpdate(workspace.getId()))
                        .isPresent(),
                this::startSync);

        var disconnect = CompletableFuture.runAsync(this::disconnect, Thread::startVirtualThread);
        start.commitAfter(disconnect, () -> assertThat(disconnect).isNotDone());

        disconnect.get(20, TimeUnit.SECONDS);
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(jdbcTemplate.queryForList(
                        "SELECT status FROM sync_job WHERE workspace_id = ? AND connection_id = ?",
                        String.class,
                        workspace.getId(),
                        connection.getId()))
                .containsExactly("CANCELLED");
    }

    @Test
    void shouldRefuseASyncStartThatWaitsForADisconnect() throws Exception {
        linkOrganization();
        var disconnect =
                HeldTransaction.holdIn(new TransactionTemplate(transactionManager), jdbcTemplate, this::disconnect);

        var start = CompletableFuture.runAsync(this::startSync, Thread::startVirtualThread);
        disconnect.commitAfter(start, () -> assertThat(start).isNotDone());

        assertThatThrownBy(() -> start.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(SyncStateConflictException.class);
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(syncJobCount()).isZero();
    }

    /** The erasure of a workspace with an organization unlinks it, which locks the workspace row. */
    private void linkOrganization() {
        var organization = new Organization();
        organization.setNativeId(System.nanoTime());
        organization.setLogin(workspace.getAccountLogin());
        organization.setHtmlUrl("https://github.com/" + workspace.getAccountLogin());
        organization.setProviderId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        workspace.setOrganizationId(organizations.save(organization).getId());
        workspace = workspaceRepository.save(workspace);
    }

    private void startSync() {
        jobs.beginJob(new SyncJobRequest(
                workspace.getId(),
                connection.getId(),
                IntegrationKind.GITHUB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.MANUAL,
                null));
    }

    private @Nullable Long syncJobCount() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM sync_job WHERE workspace_id = ? AND connection_id = ?",
                Long.class,
                workspace.getId(),
                connection.getId());
    }

    private @Nullable Long ownedOperationCount() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM provider_resource_operation_owner WHERE workspace_id = ? AND connection_id = ?",
                Long.class,
                workspace.getId(),
                connection.getId());
    }

    private void createBlockFunction() {
        schemaOwner.execute("CREATE FUNCTION "
                + BLOCK
                + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION"
                + " 'disconnect blocked'; END $$");
    }

    private void assertConnectionUntouched() {
        Connection reloaded = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(reloaded.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(reloaded.getCredentialsEncrypted()).isNotNull();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT to_state FROM connection_audit WHERE workspace_id = ? AND connection_id = ?",
                        String.class,
                        workspace.getId(),
                        connection.getId()))
                .doesNotContain("DISCONNECTED");
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .hasSize(1);
    }

    /** What the connections page reads before it offers the disconnect. */
    private String etag() {
        var read = webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), connection.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionDetailDTO.class)
                .returnResult();
        return Objects.requireNonNull(read.getResponseBody()).etag();
    }

    private WebTestClient.ResponseSpec disconnectRequest(Connection target, @Nullable String ifMatch) {
        return disconnectRequest(webTestClient, target, ifMatch);
    }

    private WebTestClient.ResponseSpec disconnectRequest(
            WebTestClient client, Connection target, @Nullable String ifMatch) {
        return preparedDisconnect(client, target, ifMatch).exchange();
    }

    private WebTestClient.RequestHeadersSpec<?> preparedDisconnect(
            WebTestClient client, Connection target, @Nullable String ifMatch) {
        return client.delete()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), target.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .headers(headers -> {
                    if (ifMatch != null) headers.set(HttpHeaders.IF_MATCH, ifMatch);
                });
    }

    private void disconnect() {
        disconnect(connection);
    }

    private void disconnect(Connection target) {
        var actor = persistAccount("disconnect administrator " + UUID.randomUUID());
        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                target,
                Cause.byAccount(
                        "DISCONNECT", "ADMIN", actor.getId(), UUID.randomUUID().toString(), null),
                strategy(IntegrationKind.GITHUB));
    }

    private Connection activeGitHubConnection(Workspace owner) {
        long installationId = System.nanoTime();
        Connection github =
                new Connection(owner.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null));
        github.setCredentials(new AppInstallationCredential(installationId, "app"), credentialConverter);
        ConnectionFixtures.reachState(github, ConnectionState.ACTIVE);
        return connectionRepository.save(github);
    }

    private void expireCredentials() {
        ScheduledLocks.free(jdbcTemplate, ConnectionProviderResourceCleanup.class, "expire");
        Objects.requireNonNull(removals.getIfAvailable()).expire();
    }

    private void storeUnreadableConnection(Duration age) {
        ConnectionFixtures.storeUnreadable(
                jdbcTemplate,
                connectionRepository,
                workspace.getId(),
                Instant.now().minus(age));
    }

    private long storeActiveUnreadableConnection() {
        return ConnectionFixtures.storeUnreadable(jdbcTemplate, connectionRepository, workspace.getId(), null);
    }

    private void expireTeardownRequest(Connection target, Duration age) {
        jdbcTemplate.update(
                "UPDATE connection SET provider_resource_cleanup_requested_at = ? WHERE workspace_id = ? AND id = ?",
                Timestamp.from(Instant.now().minus(age)),
                target.getWorkspaceId(),
                target.getId());
    }

    private ConnectionStrategy strategy(IntegrationKind kind) {
        return strategies.require(kind);
    }
}
