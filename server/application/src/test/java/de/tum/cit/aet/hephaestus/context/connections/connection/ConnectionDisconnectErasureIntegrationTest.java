package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanupAdminService;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanupDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationOwnerRepository;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.AppInstallationCredential;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.context.sync.SyncStateConflictException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRows;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceProviderResourceCleanup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspacePurgeBlockedException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
    private ConnectedRepositoryRepository repositoryToMonitorRepository;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    // A fixture changes the schema as its owner: the application role cannot.
    private final JdbcTemplate schemaOwner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private ConnectionProvisioning connect;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionQuery connectionQuery;

    @Autowired
    private ConnectedProvider provider;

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
    private SyncRequests requests;

    private Workspace workspace;
    private Connection connection;

    @BeforeEach
    void setUp() {
        String suffix = Long.toString(System.nanoTime());
        ProviderUser owner = persistUser("disconnect-erase-owner-" + suffix);
        workspace = createWorkspace(
                "disconnect-erase-" + suffix, "Disconnect Erase", "erase-org-" + suffix, AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        connection = activeGitHubConnection(workspace);
        repositoryToMonitorRepository.save(connectedRepository(
                workspace,
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                workspace.getAccountLogin() + "/disconnect-erase",
                1L));
    }

    @AfterEach
    void dropBlockers() {
        ConnectionFixtures.deleteUnreadable(jdbcTemplate, workspace.getId());
        schemaOwner.execute("DROP TRIGGER IF EXISTS " + BLOCK + " ON connection");
        schemaOwner.execute("DROP TRIGGER IF EXISTS " + BLOCK + " ON github.connected_repository");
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
        fixtureRows.update(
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
        return inWorkspace(() -> catalog.catalog(workspace.getId())).stream()
                .filter(entry -> IntegrationKind.GITLAB.equals(entry.kind()))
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
                + " BEFORE DELETE ON github.connected_repository FOR EACH ROW WHEN"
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
                .as("the workspace does not own the installation")
                .isZero();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .hasSize(1);
        // Local erasure still blocks a new connection to this installation.
        assertThatThrownBy(() -> ConnectionFixtures.connect(connectionLifecycle, ended))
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
            // The specification declares no answer for a fault, so this request goes without the comparison.
            disconnectRequest(webTestClient.mutate().filters(List::clear).build(), connection, etag())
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
    void shouldRefuseTheSameTokenWhileRemovalIsUnresolved() {
        String token = "glpat-" + UUID.randomUUID();
        connection = activeGitLabConnection(workspace, token);
        disconnect();
        assertThatThrownBy(() -> addGroup(token)).isInstanceOf(ResponseStatusException.class);
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(ownedOperationCount()).isOne();
    }

    @Test
    void shouldNotRetargetTheOldRemovalWhenAFreshTokenIsConnected() {
        connection = activeGitLabConnection(workspace, "glpat-" + UUID.randomUUID());
        disconnect();
        var old = operationRows
                .findById(operationReferences
                        .findByWorkspaceIdAndConnectionId(workspace.getId(), connection.getId())
                        .getFirst()
                        .getOperation()
                        .getId())
                .orElseThrow()
                .resource();
        long fresh = addGroup("glpat-" + UUID.randomUUID());
        assertThat(connectionRepository.findById(fresh).orElseThrow().getState())
                .isEqualTo(ConnectionState.ACTIVE);
        assertThat(operationRows
                        .findByIdentityHash(old.identity())
                        .orElseThrow()
                        .resource())
                .isEqualTo(old);
    }

    @UnboundEntryPoint
    @Test
    void shouldEraseAnExpiredCredentialWithoutReleasingItsUnresolvedIdentity() {
        connection = activeGitLabConnection(workspace, "glpat-" + UUID.randomUUID());
        disconnect();
        fixtureRows.update(
                "UPDATE connection SET provider_resource_cleanup_requested_at = ? WHERE workspace_id = ? AND id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofHours(25))),
                workspace.getId(),
                connection.getId());
        expireCredentials();
        Connection erased = stored(connection);
        assertThat(erased.getCredentialsEncrypted()).isNull();
        assertThat(ownedOperationCount()).isOne();
    }

    @UnboundEntryPoint
    @Test
    void shouldEraseTheOtherExpiredCredentialsWhenOneConnectionCannotBeErased() {
        connection = activeGitLabConnection(workspace, "glpat-" + UUID.randomUUID());
        disconnect(connection);
        ProviderUser otherOwner = persistUser("disconnect-erase-poisoned-" + System.nanoTime());
        Workspace other = createWorkspace(
                "disconnect-poisoned-" + System.nanoTime(),
                "Disconnect Poisoned",
                "poisoned-org-" + System.nanoTime(),
                AccountType.ORG,
                otherOwner);
        Connection poisoned = activeGitLabConnection(other, "glpat-" + UUID.randomUUID());
        disconnect(poisoned);
        // The poisoned connection expired first, so the sweep reaches it before the healthy one.
        expireTeardownRequest(poisoned, Duration.ofHours(26));
        expireTeardownRequest(connection, Duration.ofHours(25));
        createBlockFunction();
        schemaOwner.execute("CREATE TRIGGER " + BLOCK + " BEFORE UPDATE ON connection FOR EACH ROW WHEN (OLD.id = "
                + poisoned.getId() + ") EXECUTE FUNCTION " + BLOCK + "()");

        expireCredentials();

        assertThat(stored(poisoned).getCredentialsEncrypted()).isNotNull();
        assertThat(stored(connection).getCredentialsEncrypted()).isNull();
    }

    /** An older server reads a connection of a tool that a later one added. */
    @UnboundEntryPoint
    @Test
    void shouldEraseTheOtherExpiredCredentialsWhenOneConnectionCannotBeRead() {
        connection = activeGitLabConnection(workspace, "glpat-" + UUID.randomUUID());
        disconnect();
        expireTeardownRequest(connection, Duration.ofHours(25));
        // It expired first, so the sweep reaches it before the other one.
        storeUnreadableConnection(Duration.ofHours(26));

        expireCredentials();

        assertThat(stored(connection).getCredentialsEncrypted()).isNull();
    }

    @Test
    void shouldConnectWhileAConnectionOfAnotherToolCannotBeRead() {
        disconnect();
        storeUnreadableConnection(Duration.ofHours(1));
        long group = addGroup("glpat-" + UUID.randomUUID());
        assertThat(connectionRepository.findById(group).orElseThrow().getState())
                .isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldStartAConnectAttemptWhileAConnectionOfAnotherToolCannotBeRead() {
        storeUnreadableConnection(Duration.ofHours(1));

        var attempt = inWorkspace(() -> new ConnectAttempts(applicationConnections)
                .start(workspace.getId(), IntegrationKind.GITHUB, Instant.now(), 1L));

        assertThat(attempt.connectionId()).isNull();
        assertThat(attempt.kind()).isEqualTo(IntegrationKind.GITHUB);
        assertThat(attempt.workspaceId()).isEqualTo(workspace.getId());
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

        assertThat(inWorkspace(() -> connectionQuery.hasProblem(workspace.getId(), connection.getId())))
                .isFalse();
        assertThat(inWorkspace(() -> connectionQuery.find(workspace.getId(), connection.getId())))
                .isEmpty();
    }

    @Test
    void shouldListTheToolsThatAMemberCanLinkWhileAConnectionCannotBeRead() {
        storeUnreadableConnection(Duration.ofHours(1));

        assertThat(inWorkspace(() -> provider.findLinkable(workspace.getId()))).isEmpty();
    }

    @Test
    void shouldRecognizeTheActiveSourceWhileAnActiveConnectionOfAnotherToolCannotBeRead() {
        storeActiveUnreadableConnection();

        assertThat(inWorkspace(() -> connectionQuery.activeSources(workspace.getId())))
                .anySatisfy(source -> {
                    assertThat(source.type()).isEqualTo(IntegrationKind.GITHUB.providerType());
                    assertThat(source.origin()).isEqualTo("https://github.com");
                });
    }

    @Test
    void shouldListTheWorkspacesOfAMemberWhileAnActiveConnectionCannotBeRead() {
        storeActiveUnreadableConnection();

        assertThat(provider.findAll(List.of(workspace.getId())))
                .hasEntrySatisfying(
                        workspace.getId(),
                        listing -> assertThat(listing.linkHosts()).containsExactly("github.com"));
    }

    @Test
    void shouldShowTheIntegrationsWhileAConnectionCannotBeRead() {
        storeActiveUnreadableConnection();

        assertThat(inWorkspace(() -> catalog.catalog(workspace.getId())))
                .filteredOn(entry -> Objects.equals(entry.connectionId(), connection.getId()))
                .hasSize(1);
        assertThat(inWorkspace(() -> catalog.listForWorkspace(workspace.getId())))
                .hasSize(1);
    }

    @Test
    void shouldBlockPurgeWhileAnUnreadableConnectionHoldsData() {
        long unreadable = storeActiveUnreadableConnection();
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> beforePurge.removeBeforePurge(workspace.getId(), () -> true));
        assertPurgeBlocked();
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.ACTIVE);
        fixtureRows.update(
                "UPDATE connection SET state = 'DISCONNECTED', erase_after = now() WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                unreadable);
        assertPurgeBlocked();
        assertThat(fixtureRows.queryForObject(
                        "SELECT erase_after IS NOT NULL FROM connection WHERE workspace_id = ? AND id = ?",
                        Boolean.class,
                        workspace.getId(),
                        unreadable))
                .isTrue();
    }

    private void assertPurgeBlocked() {
        var transaction = new TransactionTemplate(transactionManager);
        assertThatThrownBy(() -> OrganizationJobs.workspace(workspace.getId())
                        .run(() -> transaction.executeWithoutResult(
                                status -> purge.deleteWorkspaceData(workspace.getId()))))
                .isInstanceOf(WorkspacePurgeBlockedException.class);
    }

    @Test
    void shouldKeepOnlyTheUnrecordedRemovalsOfEndedConnectionsThatCannotBeRead() {
        long recorded = ConnectionFixtures.storeUnreadable(
                jdbcTemplate, connectionRepository, workspace.getId(), Instant.now());
        fixtureRows.update(
                "UPDATE connection SET provider_resource_cleanup_recorded_for_generation = lifecycle_generation"
                        + " WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                recorded);
        long unrecorded = ConnectionFixtures.storeUnreadable(
                jdbcTemplate, connectionRepository, workspace.getId(), Instant.now());

        fixtureSql
                .transactionsOf(workspace.getId())
                .executeWithoutResult(status -> purge.deleteWorkspaceData(workspace.getId()));

        assertThat(fixtureRows.queryForList(
                        "SELECT id FROM connection WHERE workspace_id = ? AND kind = 'RETIRED'"
                                + " AND provider_resource_cleanup_requested_at IS NOT NULL",
                        Long.class,
                        workspace.getId()))
                .containsExactly(unrecorded);
    }

    /** An older server reconnects without clearing the date. */
    @Test
    void shouldIgnoreTheErasureDateOfAnActiveConnection() {
        fixtureRows.update(
                "UPDATE connection SET erase_after = ? WHERE workspace_id = ? AND id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofHours(1))),
                workspace.getId(),
                connection.getId());

        assertThatCode(() -> connectionLifecycle.requireNothingToErase(
                        workspace.getId(), IntegrationKind.GITHUB, connection.getProviderAccountId()))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldEraseLocallyWithoutAnOperationAgainstTheSharedApp() {
        fixtureSql
                .transactionsOf(workspace.getId())
                .executeWithoutResult(status -> purge.deleteWorkspaceData(workspace.getId()));
        Connection erased = connectionRepository.findById(connection.getId()).orElseThrow();
        assertThat(erased.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(erased.getCredentialsEncrypted()).isNull();
        assertThat(repositoryToMonitorRepository.findByWorkspaceId(workspace.getId()))
                .isEmpty();
        assertThat(ownedOperationCount()).isZero();
    }

    @UnboundEntryPoint
    @Test
    void shouldNotRecreateAReleasedFenceOnAnOldWakeOrCredentialExpiry() {
        connection = activeGitLabConnection(workspace, "glpat-" + UUID.randomUUID());
        disconnect();
        var current = stored(connection);
        releaseRemoval(current);
        ConnectionProviderResourceCleanup expiry = Objects.requireNonNull(removals.getIfAvailable());
        expiry.on(new ConnectionProviderResourceCleanupRequested(current.getId(), workspace.getId()));
        assertThat(ownedOperationCount()).isZero();
        fixtureRows.update(
                "UPDATE connection SET provider_resource_cleanup_requested_at = ? WHERE workspace_id = ? AND id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofHours(25))),
                workspace.getId(),
                current.getId());
        expireCredentials();
        expiry.on(new ConnectionProviderResourceCleanupRequested(current.getId(), workspace.getId()));
        assertThat(ownedOperationCount()).isZero();
        assertThat(stored(current).getCredentialsEncrypted()).isNull();
    }

    /** The disconnect waits for the workspace behind a role change, so the role counts as it is afterwards. */
    @Test
    @WithMentorUser
    void shouldKeepTheConnectionWhenTheAdminLosesTheRoleWhileTheDisconnectWaits() throws Exception {
        ProviderUser admin = persistUser("mentor");
        ensureMembership(workspace, admin, WorkspaceRole.ADMIN);
        var request = preparedDisconnect(webTestClient, connection, etag());
        var demotion = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbcTemplate,
                () -> MembershipRows.demote(jdbcTemplate, workspace.getId(), accountId(admin)));

        var response = CompletableFuture.supplyAsync(request::exchange);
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

        var disconnect = CompletableFuture.runAsync(OrganizationJobs.capture(this::disconnect));
        start.commitAfter(disconnect, () -> assertThat(disconnect).isNotDone());

        disconnect.get(20, TimeUnit.SECONDS);
        assertThat(connectionRepository
                        .findById(connection.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(fixtureRows.queryForList(
                        "SELECT status FROM sync_job WHERE workspace_id = ? AND connection_id = ?",
                        String.class,
                        workspace.getId(),
                        connection.getId()))
                .containsExactly("CANCELLED");
    }

    @Test
    void shouldRefuseASyncStartThatWaitsForADisconnect() throws Exception {
        linkOrganization();
        var disconnect = OrganizationJobs.workspace(workspace.getId())
                .call(() -> HeldTransaction.holdIn(
                        new TransactionTemplate(transactionManager), jdbcTemplate, this::disconnect));

        var start = CompletableFuture.runAsync(OrganizationJobs.capture(this::startSync));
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
        organization.setLogin(Objects.requireNonNull(workspace.getAccountLogin()));
        organization.setHtmlUrl("https://github.com/" + workspace.getAccountLogin());
        organization.setServerId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        workspace = workspaceRepository.save(workspace);
        WorkspaceTestFixtures.linkOrganization(
                workspace, organizations.save(organization).getId());
    }

    private <T> T inWorkspace(Supplier<T> request) {
        return WorkFixtures.inWorkspace(workspace.getId(), request);
    }

    private void startSync() {
        assertThat(inWorkspace(() -> requests.request(
                        new SyncJobRequest(
                                workspace.getId(),
                                connection.getId(),
                                IntegrationKind.GITHUB,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.MANUAL,
                                null),
                        null)))
                .isPresent();
    }

    private @Nullable Long syncJobCount() {
        return fixtureRows.queryForObject(
                "SELECT count(*) FROM sync_job WHERE workspace_id = ? AND connection_id = ?",
                Long.class,
                workspace.getId(),
                connection.getId());
    }

    private @Nullable Long ownedOperationCount() {
        return fixtureRows.queryForObject(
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
        assertThat(fixtureRows.queryForList(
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
        // A test that starts a job has no organization, and the endpoint always has one.
        fixtureSql
                .first()
                .bind()
                .run(() -> ConnectionFixtures.disconnect(
                        connectionLifecycle,
                        erasures,
                        target,
                        Cause.byAccount(
                                "DISCONNECT",
                                "ADMIN",
                                actor.getId(),
                                UUID.randomUUID().toString(),
                                null),
                        strategy(target.getKind())));
    }

    /** The token belongs to a bot user of GitLab, so its removal is part of the disconnect. */
    private Connection activeGitLabConnection(Workspace owner, String token) {
        var config = new GitLabConfig(
                "https://gitlab-disconnect-answer.example.test",
                System.nanoTime(),
                new TokenMetadata(null, Instant.EPOCH, true));
        var source = new Connection(owner.getId(), IntegrationKind.GITLAB, config);
        source.setCredentials(new BearerToken(token, null), credentialConverter);
        ConnectionFixtures.reachState(source, ConnectionState.ACTIVE);
        return fixtureSql.read(jdbc -> connectionRepository.save(source));
    }

    private long addGroup(String token) {
        var config = new GitLabConfig("https://gitlab-disconnect-answer.example.test", System.nanoTime(), null);
        return Objects.requireNonNull(fixtureSql
                .transactionsOf(workspace.getId())
                .execute(status -> connect.addSource(
                        workspace.getId(),
                        config,
                        "another-group",
                        token,
                        UUID.randomUUID().toString())));
    }

    private Connection activeGitHubConnection(Workspace owner) {
        long installationId = System.nanoTime();
        Connection github =
                new Connection(owner.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null));
        github.setCredentials(new AppInstallationCredential(installationId, "app"), credentialConverter);
        ConnectionFixtures.reachState(github, ConnectionState.ACTIVE);
        return connectionRepository.save(github);
    }

    private void releaseRemoval(Connection current) {
        var operation = fixtureSql.read(jdbc -> {
            var ref = operationReferences
                    .findByWorkspaceIdAndConnectionId(workspace.getId(), current.getId())
                    .getFirst();
            return operationRows.findById(ref.getOperation().getId()).orElseThrow();
        });
        var actor = persistAccount("operation release " + UUID.randomUUID());
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Objects.requireNonNull(actor.getId()).toString(), new String[] {"app_admin"}, "operation-release"));
        var admin = fixtureSql.asCaller(removalAdmin);
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> admin.release(
                        workspace.getId(), current.getId(), operation.getId(), true, operation.getIdentityHash()));
    }

    /** Reads the row in its workspace, also in a test of a job, which has none. */
    private Connection stored(Connection of) {
        return Objects.requireNonNull(fixtureSql
                .transactionsOf(of.getWorkspaceId())
                .execute(status -> connectionRepository.findById(of.getId()).orElseThrow()));
    }

    private void expireCredentials() {
        ScheduledLocks.free(jdbcTemplate, ConnectionProviderResourceCleanup.class, "expire");
        Objects.requireNonNull(removals.getIfAvailable()).expire();
    }

    private void storeUnreadableConnection(Duration age) {
        fixtureSql
                .first()
                .bind()
                .run(() -> ConnectionFixtures.storeUnreadable(
                        jdbcTemplate,
                        connectionRepository,
                        workspace.getId(),
                        Instant.now().minus(age)));
    }

    private long storeActiveUnreadableConnection() {
        return ConnectionFixtures.storeUnreadable(jdbcTemplate, connectionRepository, workspace.getId(), null);
    }

    private void expireTeardownRequest(Connection target, Duration age) {
        fixtureRows.update(
                "UPDATE connection SET provider_resource_cleanup_requested_at = ? WHERE workspace_id = ? AND id = ?",
                Timestamp.from(Instant.now().minus(age)),
                target.getWorkspaceId(),
                target.getId());
    }

    private ConnectionStrategy strategy(IntegrationKind kind) {
        return strategies.require(kind);
    }
}
