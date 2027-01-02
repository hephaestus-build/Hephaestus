package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.KeptData;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAudit;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberConnections;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Tag("unit")
class ConnectionLifecycleServiceTest extends BaseUnitTest {

    @Mock
    private ConnectionRepository connectionRepository;

    @Mock
    private ConnectionAuditRepository auditRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private PlatformTransactionManager transactionManager;

    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");
    private static final Instant ERASE_AFTER = Instant.parse("2026-11-10T12:00:00Z");

    private static final ProviderUninstalls.Report REPORT =
            new ProviderUninstalls.Report("TOKENS_REVOKED", "removal", "the provider refused it");

    @Mock
    private ProviderResourceAdoption adoption;

    @Mock
    private ProviderResourceRegistrations resourceRegistrations;

    private final ConnectionErasures erasures = mock(ConnectionErasures.class);
    private CredentialBundleConverter credentialConverter;
    private ConnectionLifecycle connectionLifecycle;
    private final IntegrationCatalog tools = mock(IntegrationCatalog.class);
    private final SourceProviderNamespaces namespaces = mock(SourceProviderNamespaces.class);
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        // Stands in for the transaction a proxied call runs in, so after-commit work can be
        // registered.
        TransactionSynchronizationManager.initSynchronization();
        // Real converter so the credential-purge case operates on a genuine AES-GCM blob,
        // not a mock stand-in.
        credentialConverter = new CredentialBundleConverter("a".repeat(32));
        // Provider resource cleanup runs through a TransactionTemplate over this manager; a stub status is
        // enough to let the template execute, and it lets us assert the propagation it asked for.
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        connectionLifecycle = new ConnectionLifecycle(
                connectionRepository,
                new ConnectionChangeLogWriter(connectionRepository, auditRepository),
                credentialConverter,
                eventPublisher,
                namespaces,
                Clock.fixed(NOW, ZoneOffset.UTC),
                mock(ConnectionResources.class),
                adoption,
                resourceRegistrations,
                erasures,
                tools,
                mock(MemberConnections.class),
                mock(OwnerScope.class));
        lenient()
                .when(tools.connectableKinds())
                .thenReturn(TestTool.connectable().collect(Collectors.toSet()));
        for (var kind : List.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB, IntegrationKind.OUTLINE))
            lenient().when(tools.storesDataByConnection(kind)).thenReturn(true);
        workspace = new Workspace();
        workspace.setId(7L);
        lenient()
                .when(connectionRepository.findLifecycleVersion(anyLong(), anyLong()))
                .thenReturn(Optional.of(0L));
        // transition() returns the saved entity; echo it back so callers see the mutated row.
        lenient().when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(connectionRepository.saveAndFlush(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void clearSynchronization() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void shouldBindTheAppServerBeforeInsertionAndRejectADifferentServerOnReconnect() {
        var config = new FigmaConfig(UUID.randomUUID(), "writer", false, null);
        var opening = new Connection(7L, IntegrationKind.FIGMA, config);
        when(namespaces.appServer(opening)).thenReturn(41L, 42L);

        connectionLifecycle.bindApp(opening);

        assertThat(opening.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(opening.getServerId()).isEqualTo(41L);
        assertThatThrownBy(() -> connectionLifecycle.bindApp(opening)).isInstanceOf(IllegalStateException.class);
        assertThat(opening.getServerId()).isEqualTo(41L);
    }

    @Test
    void shouldConnectANewConnectionAndRecordItsFirstState() {
        Connection connection = newConnection();

        Connection result = connectionLifecycle.connectNew(connection, automatic("corr-1", "linked"));

        assertThat(result.getState()).isEqualTo(ConnectionState.ACTIVE);

        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getFromState())
                .as("a new connection had no state")
                .isNull();
        assertThat(audit.getValue().getToState()).isEqualTo("ACTIVE");
        assertThat(audit.getValue().getEventType()).isEqualTo("INSTALL_BIND");
        assertThat(audit.getValue().getCorrelationId()).isEqualTo("corr-1");
        assertThat(audit.getValue().getDetail()).isEqualTo("linked");
        verify(connectionRepository).save(connection);
    }

    @Test
    void shouldConnectAgainAfterThePersonCameBackFromTheProvider() {
        Connection connection = connectionInState(ConnectionState.DISCONNECTED);

        Connection result =
                connectionLifecycle.connect(connection, new ConnectFinalization.Completed("100", null, "acme"), 42L);

        assertThat(result.getState()).isEqualTo(ConnectionState.ACTIVE);
        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getFromState()).isEqualTo("DISCONNECTED");
        assertThat(audit.getValue().getToState()).isEqualTo("ACTIVE");
        assertThat(audit.getValue().getEventType()).isEqualTo("OAUTH_COMPLETE");
        assertThat(audit.getValue().getActorKind()).isEqualTo("USER");
        assertThat(audit.getValue().getActorAccountId()).isEqualTo(42L);
        assertThat(audit.getValue().getCorrelationId()).startsWith("oauth-55-");
        assertThat(audit.getValue().getDetail()).isEqualTo("acme");
    }

    @Test
    void shouldConnectAgainWithACredentialThatTheStrategyChecked() {
        Connection connection = connectionInState(ConnectionState.DISCONNECTED);

        Connection result = connectionLifecycle.connect(
                connection,
                new CheckedConnect.ReconnectSource(
                        new BearerToken("new", null),
                        connection.getId(),
                        new TokenCheck.Account("group", AccountType.ORG),
                        connection.getConfig()),
                42L);

        assertThat(result.getState()).isEqualTo(ConnectionState.ACTIVE);
        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getEventType()).isEqualTo("INITIATE");
        assertThat(audit.getValue().getActorKind()).isEqualTo("ADMIN");
        assertThat(audit.getValue().getActorAccountId()).isEqualTo(42L);
        assertThat(audit.getValue().getCorrelationId()).startsWith("initiate-55-");
    }

    @Test
    void shouldRefuseAResultThatIsAboutAnotherAccount() {
        Connection connection = connectionInState(ConnectionState.DISCONNECTED);
        var elsewhere = new ConnectFinalization.Completed("200", null, "acme");

        assertThatThrownBy(() -> connectionLifecycle.connect(connection, elsewhere, 42L))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        verify(connectionRepository, never()).save(any());
    }

    /** The webhooks of the earlier lifetime wait for their removal. The new one must not claim them. */
    @Test
    void shouldForgetTheHooksOfTheEarlierLifetimeBeforeAReconnectIsActive() {
        var config = new GitLabConfig("https://gitlab.example", 12L, null);
        Connection connection = connection(56L, IntegrationKind.GITLAB, config);
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        var stateAtTheForgetting = new AtomicReference<ConnectionState>();
        doAnswer(call -> {
                    stateAtTheForgetting.set(connection.getState());
                    return null;
                })
                .when(resourceRegistrations)
                .forgetHooks(connection);

        ConnectionFixtures.connect(connectionLifecycle, connection);

        assertThat(stateAtTheForgetting).hasValue(ConnectionState.DISCONNECTED);
        assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
        verify(adoption).requireAdoptableChange(connection, config, null);
    }

    @Test
    void shouldRefuseToConnectWhenTheConnectionStartedAndEndedAfterTheCallerReadIt() {
        Connection stale = newConnection();
        Connection authoritative = connectionInState(ConnectionState.DISCONNECTED);
        when(connectionRepository.findByIdAndWorkspaceId(stale.getId(), workspace.getId()))
                .thenReturn(Optional.of(authoritative));

        assertThatThrownBy(() -> ConnectionFixtures.connect(connectionLifecycle, stale))
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(stale.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(authoritative.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        verify(auditRepository, never()).save(any());
        verify(connectionRepository, never()).save(any());
    }

    @Test
    void shouldClearTheCredentialWhenAnotherConnectionReplacesThisOne() {
        Connection connection = connectionInState(ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("ghp-secret", null), credentialConverter);
        connection.markCredentialRotationFailed(Instant.parse("2026-09-03T12:00:00Z"));
        assertThat(connection.getCredentialsEncrypted()).isNotNull();
        assertThat(connection.getCredentialsAlg()).isEqualTo(CredentialBundleConverter.ALGORITHM_TAG);

        assertThat(connectionLifecycle.replace(connection, cause("corr-9"), 2L)).isTrue();

        assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
        assertThat(connection.getCredentialsAlg()).isNull();
        assertThat(connection.getCredentialsKeyVersion()).isNull();
        assertThat(connection.getCredentialsReencryptionFailedAt()).isNull();
        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getToState()).isEqualTo("DISCONNECTED");
        verify(erasures, never()).erase(any());
    }

    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldForgetTheHooksWithEachEnding(Ending ending) {
        Connection connection = connectionInState(ConnectionState.ACTIVE);

        endWith(ending, connection, cause("hooks"), connection.fencingToken());

        verify(resourceRegistrations).forgetHooks(connection);
    }

    /** The event is what stops a running sync. An admin's disconnect keeps the credential for the provider cleanup. */
    @ParameterizedTest
    @EnumSource(value = Ending.class, mode = EnumSource.Mode.EXCLUDE, names = "DISCONNECT")
    void shouldClearTheCredentialAndTellThatTheConnectionEnded(Ending ending) {
        Connection connection = connectionInState(ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("ghp-secret", null), credentialConverter);

        assertThat(endWith(ending, connection, cause("corr-p"), connection.fencingToken()))
                .isTrue();

        assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
        verify(eventPublisher)
                .publishEvent(new ConnectionLifecycleEvent.Deactivated(
                        55L,
                        7L,
                        IntegrationKind.GITHUB,
                        connection.getLifecycleGeneration(),
                        ending == Ending.REFUSED_CREDENTIAL || ending == Ending.PROVIDER_RESOURCE_CLEANUP));
    }

    /** One order of locks for every ending, so none of them can deadlock with a sync start. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldLockTheWorkspaceAndItsProviderResourcesBeforeTheConnection(Ending ending) {
        Connection connection = connectionInState(ConnectionState.ACTIVE);

        endWith(ending, connection, cause("order"), connection.fencingToken());

        var order = inOrder(adoption, connectionRepository);
        order.verify(adoption).coordinateEnding(eq(7L), any());
        order.verify(connectionRepository).acquireLifecycleLock(55L, 7L);
    }

    @Test
    void disconnectsAStoredConnectionOfAWithdrawnToolWithoutProviderResourceCleanup() {
        var stored = connection(55L, TestTool.KIND, new TestTool.Settings(null));
        connectionLifecycle.disconnect(stored, adminCause(), null);
        assertThat(stored.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored.getProviderResourceCleanupRequestedAt()).isNull();
        assertThat(stored.getEraseAfter()).isEqualTo(NOW);
        verify(erasures, never()).erase(any());
    }

    @Test
    void shouldEraseRestoredDataEvenWhenTheConnectionStrategyIsGone() {
        var stored = connection(55L, TestTool.KIND, new TestTool.Settings(null));
        var recovery = new RestoredConnectionErasure(
                connectionRepository, connectionLifecycle, erasures, Clock.fixed(NOW, ZoneOffset.UTC));
        var ref = new WorkspaceConnectionRef(stored.getKind(), 7L, stored.getProviderAccountId(), 55L);
        assertThat(recovery.disconnectAgain(7L, 55L, NOW)).isTrue();
        verify(erasures).erase(ref);
        assertThat(stored.getState()).isEqualTo(ConnectionState.DISCONNECTED);

        // The database has nothing left to erase, but the sessions can come from an older backup.
        assertThat(recovery.disconnectAgain(7L, 55L, NOW)).isFalse();
        verify(erasures).erase(ref);
        verify(erasures).repeatOutside(ref, NOW);
    }

    @Test
    void refusesToDisconnectAnIntegrationWithAMissingEraseStrategy() {
        var stored = connectionInState(ConnectionState.ACTIVE);
        assertThatThrownBy(() -> connectionLifecycle.disconnect(stored, adminCause(), null))
                .isInstanceOf(ConnectionModeConflictException.class)
                .hasMessageContaining("turned off on this instance");
        assertThat(stored.getState()).isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldEndAccessAndMakeTheErasureDueWithoutErasing() {
        Connection connection = connectionInState(ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("xoxb-secret", null), credentialConverter);
        ConnectionStrategy strategy = mock(ConnectionStrategy.class);
        InOrder order = inOrder(connectionRepository, auditRepository, erasures);

        connectionLifecycle.disconnect(connection, adminCause(), strategy);

        order.verify(connectionRepository).acquireLifecycleLock(connection.getId(), workspace.getId());
        order.verify(auditRepository).save(any(ConnectionAudit.class));
        order.verify(erasures).recordEnd(workspace.getId(), connection.getId(), NOW, true);
        verify(erasures, never()).erase(any());
        assertThat(connection.getEraseAfter()).isEqualTo(NOW);
        assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection.getCredentialsEncrypted()).isNotNull();
        assertThat(connection.getProviderResourceCleanupRequestedAt()).isEqualTo(NOW);
        verify(eventPublisher)
                .publishEvent(new ConnectionProviderResourceCleanupRequested(connection.getId(), workspace.getId()));
        // Conversations drop what the connection made readable when they hear this, and a running sync stops.
        verify(eventPublisher)
                .publishEvent(new ConnectionLifecycleEvent.Deactivated(
                        connection.getId(), 7L, IntegrationKind.GITHUB, connection.getLifecycleGeneration(), true));
    }

    /** An admin who disconnects an earlier state must not stop the running sync of the current one. */
    @Test
    void shouldTellNobodyThatItEndedWhenTheCallerRefusesTheLockedConnection() {
        Connection connection = connectionInState(ConnectionState.ACTIVE);
        ConnectionStrategy strategy = mock(ConnectionStrategy.class);
        var refused = new PreconditionFailedException();

        assertThatThrownBy(() -> connectionLifecycle.disconnect(connection, adminCause(), strategy, locked -> {
                    verify(connectionRepository).acquireLifecycleLock(connection.getId(), workspace.getId());
                    throw refused;
                }))
                .isSameAs(refused);

        verifyNoInteractions(strategy, eventPublisher, auditRepository);
        assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
    }

    /** A reconnect can also register another webhook, and the caller must learn that the connection changed. */
    @Test
    void shouldLetTheCallerRefuseTheLockedConnectionBeforeItsProviderResourcesAreCompared() {
        Connection connection = connectionInState(ConnectionState.ACTIVE);
        lenient()
                .doThrow(new TransientDataAccessResourceException("another webhook"))
                .when(adoption)
                .requireCoordinated(any(), any());
        var refused = new PreconditionFailedException();

        assertThatThrownBy(() -> connectionLifecycle.disconnect(
                        connection, adminCause(), mock(ConnectionStrategy.class), locked -> {
                            throw refused;
                        }))
                .isSameAs(refused);
    }

    @Test
    void shouldAskForANewCheckWhenTheCredentialChangedAfterTheProviderRefusedIt() {
        var connection = connectionInState(ConnectionState.ACTIVE);
        var refused = connection.fencingToken();
        connection.setCredentials(null, credentialConverter);

        assertThatThrownBy(() -> connectionLifecycle.recordRefusedCredential(7L, refused, REPORT, ERASE_AFTER))
                .isInstanceOf(OptimisticLockingFailureException.class);

        verify(connectionRepository).acquireLifecycleLock(55L, 7L);
        assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
        verify(connectionRepository, never()).save(any(Connection.class));
    }

    @Test
    void shouldSetTheErasureDateOnceWhenTheProviderRemovedTheInstallation() {
        var connection = connectionInState(ConnectionState.ACTIVE);
        var refused = connection.fencingToken();

        assertThat(connectionLifecycle.recordRefusedCredential(7L, refused, REPORT, ERASE_AFTER))
                .isTrue();
        assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection.hasCredentials()).isFalse();
        assertThat(connection.getEraseAfter()).isEqualTo(ERASE_AFTER);
        assertThat(connectionLifecycle.recordRefusedCredential(7L, refused, REPORT, ERASE_AFTER.plusSeconds(1)))
                .isFalse();
        assertThat(connection.getEraseAfter()).isEqualTo(ERASE_AFTER);
        verify(erasures).recordEnd(7L, 55L, ERASE_AFTER, false);
        verify(connectionRepository).save(any(Connection.class));
        verify(eventPublisher)
                .publishEvent(new ConnectionLifecycleEvent.Deactivated(
                        55L, 7L, IntegrationKind.GITHUB, connection.getLifecycleGeneration(), true));
    }

    @Test
    void shouldMakeTheErasureOfARemovedConnectionDueNowWhenAnAdminAsks() {
        var connection = removedConnection();
        var strategy = mock(ConnectionStrategy.class);

        connectionLifecycle.disconnect(connection, adminCause(), strategy);
        connectionLifecycle.disconnect(connection, adminCause(), strategy);

        assertThat(connection.getEraseAfter()).isEqualTo(NOW);
        verify(erasures).recordEnd(7L, 55L, NOW, false);
        verify(erasures, never()).erase(any());
        verify(eventPublisher, never()).publishEvent(any(ConnectionProviderResourceCleanupRequested.class));
    }

    @Test
    void shouldRefuseOnlyTheSourceWhoseErasureIsDueWhenNeitherTokenNamesAnAccount() {
        var config = new GitHubPatConfig(null);
        var due = connection(11L, IntegrationKind.GITHUB, config);
        var peer = connection(12L, IntegrationKind.GITHUB, config);
        ConnectionFixtures.removeAndKeepData(due, NOW);
        ConnectionFixtures.removeAndKeepData(peer, ERASE_AFTER);

        assertThatThrownBy(() -> ConnectionFixtures.connect(connectionLifecycle, due))
                .isInstanceOf(ConnectionDataKeptException.class)
                .hasMessageContaining("still erasing")
                .satisfies(refused ->
                        assertThat(TransientFailures.isTransient(refused)).isTrue());
        assertThatCode(() -> connectionLifecycle.requireNothingToErase(7L, IntegrationKind.GITHUB, null))
                .doesNotThrowAnyException();
        assertThatCode(() -> connectionLifecycle.requireNothingToErase(7L, IntegrationKind.GITLAB, "42"))
                .doesNotThrowAnyException();
        ConnectionFixtures.connect(connectionLifecycle, peer);
        verify(connectionRepository, never()).findKeptData(7L);
        assertThat(peer.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(peer.getEraseAfter()).isNull();
        verify(erasures).recordKept(7L, 12L);
        assertThat(due.getEraseAfter()).isEqualTo(NOW);
    }

    @Test
    void shouldLetOnlyTheSameTeamReturnBeforeTheDateWhenItsDataIsWorkspaceWide() {
        when(connectionRepository.findKeptData(7L))
                .thenReturn(List.of(
                        new KeptData(IntegrationKind.OUTLINE, "100", NOW),
                        new KeptData(IntegrationKind.SLACK, "100", ERASE_AFTER)));

        assertThatThrownBy(() -> connectionLifecycle.requireNothingToErase(7L, IntegrationKind.SLACK, "200"))
                .isInstanceOf(ConnectionDataKeptException.class)
                .hasMessageContaining("Erase now");
        assertThatCode(() -> connectionLifecycle.requireNothingToErase(7L, IntegrationKind.SLACK, "100"))
                .doesNotThrowAnyException();
        assertThatCode(() -> connectionLifecycle.requireNothingToErase(7L, IntegrationKind.OUTLINE, "200"))
                .as("each stored row of Outline names its connection")
                .doesNotThrowAnyException();
    }

    @Test
    void shouldEraseAnEndedConnectionOfAPurgedWorkspaceAndClearItsDate() {
        var connection = removedConnection();
        var erase = mock(Runnable.class);

        connectionLifecycle.disconnectForErasure(connection, cause("purge"), erase);
        connectionLifecycle.disconnectForErasure(connection, cause("purge"), erase);

        verify(erase).run();
        assertThat(connection.getEraseAfter()).isNull();
    }

    @Test
    void shouldGiveARestoredConnectionTheDateOfItsEnd() {
        var connection = removedConnection();

        assertThat(connectionLifecycle.endAgain(connection, cause("restore"), NOW, true))
                .isTrue();
        assertThat(connection.getEraseAfter()).isEqualTo(NOW);
        assertThat(connectionLifecycle.endAgain(connection, cause("restore"), NOW, true))
                .isFalse();

        connection.finishErasure();
        assertThat(connectionLifecycle.endAgain(connection, cause("restore"), ERASE_AFTER, true))
                .as("the restored data was erased already")
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheRestoredCredentialOnlyForARemovalThatTheEndOwes(boolean owed) {
        var connection = connectionInState(ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("glpat-secret", null), credentialConverter);

        assertThat(connectionLifecycle.endAgain(connection, cause("restore"), ERASE_AFTER, owed))
                .isTrue();

        verify(resourceRegistrations, times(owed ? 1 : 0)).requestRemoval(connection);
        assertThat(connection.hasCredentials()).isEqualTo(owed);
        assertThat(connection.getProviderResourceCleanupRequestedAt()).isEqualTo(owed ? NOW : null);
        assertThat(connection.getEraseAfter()).isEqualTo(ERASE_AFTER);
        verify(erasures).recordEnd(7L, 55L, ERASE_AFTER, owed);
    }

    @Test
    void shouldOnlyMoveTheDateOfARestoredConnectionToALaterDay() {
        var connection = removedConnection();
        var later = ERASE_AFTER.plusSeconds(60);

        assertThat(connectionLifecycle.keepAgain(connection, NOW)).isFalse();
        assertThat(connection.getEraseAfter()).isEqualTo(ERASE_AFTER);
        assertThat(connectionLifecycle.keepAgain(connection, later)).isTrue();
        assertThat(connection.getEraseAfter()).isEqualTo(later);

        connection.finishErasure();
        assertThat(connectionLifecycle.keepAgain(connection, later))
                .as("nothing waits for an erasure")
                .isFalse();
        assertThat(connection.getEraseAfter()).isNull();
    }

    @Test
    void shouldLeaveNoDateWhenThePurgeErasesTheDataItself() {
        var connection = removedConnection();

        connectionLifecycle.disconnectForErasure(connection, cause("purge"), () -> {});

        assertThat(connection.getEraseAfter()).isNull();
        verify(erasures, never()).erase(any());
    }

    private Connection removedConnection() {
        var connection = connectionInState(ConnectionState.ACTIVE);
        connectionLifecycle.recordRefusedCredential(7L, connection.fencingToken(), REPORT, ERASE_AFTER);
        return connection;
    }

    private enum Ending {
        REPLACEMENT,
        REFUSED_CREDENTIAL,
        PROVIDER_RESOURCE_CLEANUP,
        DISCONNECT,
        ERASURE
    }

    private boolean endWith(Ending ending, Connection connection, Cause cause, ConnectionFencingToken refused) {
        return switch (ending) {
            case REPLACEMENT -> connectionLifecycle.replace(connection, cause, 2L);
            case REFUSED_CREDENTIAL -> connectionLifecycle.recordRefusedCredential(7L, refused, REPORT, ERASE_AFTER);
            case PROVIDER_RESOURCE_CLEANUP ->
                connectionLifecycle.record(
                        7L, connection.getKind(), connection.getId(), "100", "PROVIDER_UNINSTALLED", "removal", "gone");
            case DISCONNECT -> connectionLifecycle.disconnect(connection, cause, mock(ConnectionStrategy.class));
            case ERASURE -> connectionLifecycle.disconnectForErasure(connection, cause, () -> {});
        };
    }

    /** A disconnect keeps the credential for the removal at the provider, so only the lifecycle number changes. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldRaiseTheCredentialGenerationOnlyWhenTheEndingDeletesTheCredential(Ending ending) {
        var connection = connectionInState(ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("ghp-secret", null), credentialConverter);
        var before = connection.fencingToken();

        assertThat(endWith(ending, connection, cause("ended"), before)).isTrue();

        var after = connection.fencingToken();
        assertThat(after.lifecycleGeneration()).isEqualTo(before.lifecycleGeneration() + 1);
        assertThat(connection.hasCredentials()).isEqualTo(ending == Ending.DISCONNECT);
        assertThat(after.credentialGeneration())
                .isEqualTo(before.credentialGeneration() + (connection.hasCredentials() ? 0 : 1));
        assertThat(connection.providerOperationWasCaptured()).isEqualTo(connection.hasCredentials());
    }

    /** The caller read the connection before it ended and came back, so its decision is about another lifetime. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldRefuseToEndALaterLifetimeBeforeCancellingASyncOrErasing(Ending ending) {
        var stale = connectionInState(ConnectionState.ACTIVE);
        var current = connectionInState(ConnectionState.ACTIVE);
        ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
        ConnectionFixtures.reachState(current, ConnectionState.ACTIVE);
        var strategy = mock(ConnectionStrategy.class);
        var erase = mock(Runnable.class);
        var request = cause("late");
        if (ending == Ending.PROVIDER_RESOURCE_CLEANUP) {
            // The provider report reads by ID before the lifecycle lock and again under it.
            when(connectionRepository.findByIdAndWorkspaceId(stale.getId(), workspace.getId()))
                    .thenReturn(Optional.of(stale))
                    .thenReturn(Optional.of(current));
        }

        assertThatThrownBy(() -> {
                    switch (ending) {
                        case DISCONNECT -> connectionLifecycle.disconnect(stale, request, strategy);
                        case ERASURE -> connectionLifecycle.disconnectForErasure(stale, request, erase);
                        default -> endWith(ending, stale, request, stale.fencingToken());
                    }
                })
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(current.getState()).isEqualTo(ConnectionState.ACTIVE);
        verifyNoInteractions(strategy, erase, erasures, eventPublisher);
        verify(auditRepository, never()).save(any());
    }

    @Test
    void shouldTellTheAdaptersThatAConnectionBecameActive() {
        var connection = connectionLifecycle.connectNew(newConnection(), automatic("corr-1", "linked"));

        verify(eventPublisher).publishEvent(new ConnectionLifecycleEvent.Activated(55L, 7L, IntegrationKind.GITHUB));
        verify(eventPublisher).publishEvent(connection.accessRestored(true, connection.getActivatedAt()));
    }

    @Test
    void shouldTellTheAdaptersThatAConnectionEnded() {
        var connection = connectionInState(ConnectionState.ACTIVE);
        connectionLifecycle.replace(connection, cause("corr-2"), 2L);

        verify(eventPublisher)
                .publishEvent(new ConnectionLifecycleEvent.Deactivated(
                        55L, 7L, IntegrationKind.GITHUB, connection.getLifecycleGeneration(), false));
    }

    private Connection connectionInState(ConnectionState state) {
        Connection connection = newConnection();
        ConnectionFixtures.reachState(connection, state);
        return connection;
    }

    private Connection newConnection() {
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));
        // Lifecycle events carry the connection id; persisted rows always have one.
        setId(connection, 55L);
        lenient()
                .when(connectionRepository.findByIdAndWorkspaceId(connection.getId(), workspace.getId()))
                .thenReturn(Optional.of(connection));
        return connection;
    }

    private Connection connection(long id, IntegrationKind kind, ConnectionConfig config) {
        Connection connection = new Connection(workspace.getId(), kind, config);
        setId(connection, id);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        lenient()
                .when(connectionRepository.findByIdAndWorkspaceId(connection.getId(), workspace.getId()))
                .thenReturn(Optional.of(connection));
        return connection;
    }

    private static Cause automatic(String correlationId, String detail) {
        return new Cause("INSTALL_BIND", "GITHUB_WEBHOOK", "actor-1", correlationId, detail);
    }

    private static Cause cause(String correlationId) {
        return new Cause("UNINSTALL", "SYSTEM", "system", correlationId, "removed");
    }

    private static Cause adminCause() {
        return Cause.byAccount("DISCONNECT", "ADMIN", 42L, "corr-disconnect", "removed");
    }

    private static void setId(Connection connection, long id) {
        ReflectionTestUtils.setField(connection, "id", id);
    }

    /** A workspace can still have two connections of one kind, and the provider answered for the named one. */
    @Test
    void shouldReplaceTheTokenOfTheNamedConnectionWhenAnotherOneIsNewer() {
        var config = new GitHubPatConfig(null);
        Connection named = connection(11L, IntegrationKind.GITHUB, config);
        Connection newer = connection(12L, IntegrationKind.GITHUB, config);
        named.setCredentials(new BearerToken("old", null), credentialConverter);
        newer.setCredentials(new BearerToken("newer", null), credentialConverter);
        lenient()
                .when(connectionRepository.findActive(7L, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(newer));
        var replaceToken = new ReplaceToken(
                connectionRepository,
                adoption,
                ConnectionFixtures.storeCredential(connectionRepository, credentialConverter));
        ReflectionTestUtils.setField(replaceToken, "entityManager", mock(EntityManager.class));

        assertThat(replaceToken.replace(7L, new BearerToken("new", null), named.fencingToken(), cause("new-token")))
                .isPresent();

        assertThat(named.credentials(credentialConverter)).contains(new BearerToken("new", null));
        assertThat(newer.credentials(credentialConverter)).contains(new BearerToken("newer", null));
    }

    @Test
    void shouldRefuseToReplaceTheTokenOfAnAppInstallation() {
        Connection app = connection(11L, IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));

        var replaceToken = new ReplaceToken(
                connectionRepository,
                mock(ProviderResourceAdoption.class),
                ConnectionFixtures.storeCredential(connectionRepository, credentialConverter));

        assertThatThrownBy(() -> replaceToken.replace(
                        7L, new BearerToken("ghp-new", null), app.fencingToken(), cause("new-token")))
                .isInstanceOf(ConnectionModeConflictException.class)
                .hasMessageContaining("uses no stored token");
        verify(connectionRepository, never()).saveAndFlush(any());
    }
}
