package de.tum.cit.aet.hephaestus.connections.connection;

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

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.figma.FigmaConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ActiveSyncJobFence;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderNames;
import de.tum.cit.aet.hephaestus.connections.repair.ConnectionResources;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
    private ActiveSyncJobFence activeSyncJobs;

    @Mock
    private PlatformTransactionManager transactionManager;

    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");
    private static final Instant ERASE_AFTER = Instant.parse("2026-11-10T12:00:00Z");

    @Mock
    private ProviderResourceRepairs resourceRepairs;

    @Mock
    private ProviderResourceRegistrations resourceRegistrations;

    private final ConnectionErasures erasures = mock(ConnectionErasures.class);
    private CredentialBundleConverter credentialConverter;
    private ConnectionLifecycle connectionLifecycle;
    private final ProviderNames.Registered tools = mock(ProviderNames.Registered.class);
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
        // Provider teardown runs through a TransactionTemplate over this manager; a stub status is
        // enough to let the template execute, and it lets us assert the propagation it asked for.
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        connectionLifecycle = new ConnectionLifecycle(
                connectionRepository,
                auditRepository,
                credentialConverter,
                eventPublisher,
                activeSyncJobs,
                mock(SourceProviderNamespaces.class),
                Clock.fixed(NOW, ZoneOffset.UTC),
                mock(ConnectionResources.class),
                resourceRepairs,
                resourceRegistrations,
                erasures,
                tools);
        // This build cannot connect Figma. A stored connection of it can still end.
        lenient().when(tools.connectableKinds()).thenReturn(EnumSet.complementOf(EnumSet.of(IntegrationKind.FIGMA)));
        // Default: the connection is free. Only the disconnect fence ever asks.
        lenient()
                .when(activeSyncJobs.requestCancelForTeardown(anyLong(), anyLong()))
                .thenReturn(Optional.empty());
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
    void shouldConnectANewConnectionAndRecordItsFirstState() {
        Connection connection = newConnection();

        Connection result = connectionLifecycle.connectNew(connection, automatic("corr-1", "linked"));

        assertThat(result.getState()).isEqualTo(IntegrationState.ACTIVE);

        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getFromState())
                .as("a new connection had no state")
                .isNull();
        assertThat(audit.getValue().getToState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(audit.getValue().getEventType()).isEqualTo("INSTALL_BIND");
        assertThat(audit.getValue().getCorrelationId()).isEqualTo("corr-1");
        assertThat(audit.getValue().getDetail()).isEqualTo("linked");
        verify(connectionRepository).save(connection);
    }

    @Test
    void shouldConnectAgainAfterThePersonCameBackFromTheProvider() {
        Connection connection = connectionInState(IntegrationState.UNINSTALLED);

        Connection result =
                connectionLifecycle.connect(connection, new ConnectFinalization.Completed("100", null, "acme"), 42L);

        assertThat(result.getState()).isEqualTo(IntegrationState.ACTIVE);
        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getFromState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(audit.getValue().getToState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(audit.getValue().getEventType()).isEqualTo("OAUTH_COMPLETE");
        assertThat(audit.getValue().getActorKind()).isEqualTo("USER");
        assertThat(audit.getValue().getActorAccountId()).isEqualTo(42L);
        assertThat(audit.getValue().getCorrelationId()).startsWith("oauth-55-");
        assertThat(audit.getValue().getDetail()).isEqualTo("acme");
    }

    @Test
    void shouldConnectAgainWithACredentialThatTheStrategyChecked() {
        Connection connection = connectionInState(IntegrationState.UNINSTALLED);

        Connection result = connectionLifecycle.connect(
                connection, new ConnectInitiation.ReconnectSource(new BearerToken("new", null), "100"), 42L);

        assertThat(result.getState()).isEqualTo(IntegrationState.ACTIVE);
        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getEventType()).isEqualTo("INITIATE");
        assertThat(audit.getValue().getActorKind()).isEqualTo("ADMIN");
        assertThat(audit.getValue().getActorAccountId()).isEqualTo(42L);
        assertThat(audit.getValue().getCorrelationId()).startsWith("initiate-55-");
    }

    @Test
    void shouldRefuseAResultThatIsAboutAnotherInstance() {
        Connection connection = connectionInState(IntegrationState.UNINSTALLED);
        var elsewhere = new ConnectFinalization.Completed("200", null, "acme");

        assertThatThrownBy(() -> connectionLifecycle.connect(connection, elsewhere, 42L))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(connectionRepository, never()).save(any());
    }

    /** The hooks of the earlier lifetime wait for their removal. The new one must not claim them. */
    @Test
    void shouldForgetTheHooksOfTheEarlierLifetimeBeforeAReconnectIsActive() {
        var config = new GitLabConfig("https://gitlab.example", 12L, null);
        Connection connection = connection(56L, IntegrationKind.GITLAB, config);
        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        var stateAtTheForgetting = new AtomicReference<IntegrationState>();
        doAnswer(call -> {
                    stateAtTheForgetting.set(connection.getState());
                    return null;
                })
                .when(resourceRegistrations)
                .forgetHooks(connection);

        ConnectionFixtures.connect(connectionLifecycle, connection);

        assertThat(stateAtTheForgetting).hasValue(IntegrationState.UNINSTALLED);
        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        verify(resourceRepairs).requireAdoptableChange(connection, config, null);
    }

    @Test
    void shouldRefuseToConnectWhenTheConnectionStartedAndEndedAfterTheCallerReadIt() {
        Connection stale = newConnection();
        Connection authoritative = connectionInState(IntegrationState.UNINSTALLED);
        when(connectionRepository.findByIdAndWorkspaceId(stale.getId(), workspace.getId()))
                .thenReturn(Optional.of(authoritative));

        assertThatThrownBy(() -> ConnectionFixtures.connect(connectionLifecycle, stale))
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(stale.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(authoritative.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(auditRepository, never()).save(any());
        verify(connectionRepository, never()).save(any());
    }

    @Test
    void shouldClearTheCredentialWhenAnotherConnectionReplacesThisOne() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("ghp-secret", null), credentialConverter);
        connection.markCredentialRotationFailed(Instant.parse("2026-09-03T12:00:00Z"));
        assertThat(connection.getCredentialsEncrypted()).isNotNull();
        assertThat(connection.getCredentialsAlg()).isEqualTo(CredentialBundleConverter.ALGORITHM_TAG);

        assertThat(connectionLifecycle.replace(connection, cause("corr-9"))).isTrue();

        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
        assertThat(connection.getCredentialsAlg()).isNull();
        assertThat(connection.getCredentialsKeyVersion()).isNull();
        assertThat(connection.getCredentialsRotationFailedAt()).isNull();
        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getToState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(erasures, never()).erase(any());
    }

    /** The hooks of an admin's disconnect stay until {@link ProviderTeardown} removed them at the provider. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldForgetTheHooksOnlyWhenTheEndingDoesNotWaitForTheProvider(Ending ending) {
        Connection connection = connectionInState(IntegrationState.ACTIVE);

        endWith(ending, connection, cause("hooks"), connection.grant());

        verify(resourceRegistrations, times(ending == Ending.DISCONNECT ? 0 : 1))
                .forgetHooks(connection);
    }

    @Test
    void shouldFindTheReferencedConnectionByItsIdAfterItEnded() {
        Connection connection = connection(58L, IntegrationKind.SLACK, new SlackConfig("team-1", "Acme", null));
        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        IntegrationRef ref = connection.toRef();

        var connections = new ConnectionService(connectionRepository, mock(CredentialReader.class));

        assertThat(connections.findReferenced(ref)).contains(connection);
        assertThat(connections.findReferenced(new IntegrationRef(
                        IntegrationKind.OUTLINE, workspace.getId(), ref.instanceKey(), ref.connectionId())))
                .isEmpty();
        verify(connectionRepository, never()).findActive(anyLong(), any());
        verify(connectionRepository, never()).findByWorkspaceIdAndKindAndInstanceKey(anyLong(), any(), any());
    }

    /** Only an admin's disconnect waits for a sync. A sync must never keep a credential that has to go. */
    @ParameterizedTest
    @EnumSource(value = Ending.class, mode = EnumSource.Mode.EXCLUDE, names = "DISCONNECT")
    void shouldClearTheCredentialWithoutAskingTheRunningSync(Ending ending) {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("ghp-secret", null), credentialConverter);

        assertThat(endWith(ending, connection, cause("corr-p"), connection.grant()))
                .isTrue();

        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
        verify(activeSyncJobs, never()).requestCancelForTeardown(anyLong(), anyLong());
    }

    /** One order of locks for every ending, so none of them can deadlock with a sync start. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldLockTheWorkspaceAndItsProviderResourcesBeforeTheConnection(Ending ending) {
        Connection connection = connectionInState(IntegrationState.ACTIVE);

        endWith(ending, connection, cause("order"), connection.grant());

        var order = inOrder(resourceRepairs, connectionRepository);
        order.verify(resourceRepairs).coordinateEnding(eq(7L), any());
        order.verify(connectionRepository).acquireLifecycleLock(55L, 7L);
    }

    @Test
    void disconnectsAStoredFigmaConnectionUnderTheJobFenceWithoutProviderTeardown() {
        var stored = connection(55L, IntegrationKind.FIGMA, new FigmaConfig());
        connectionLifecycle.disconnect(stored, adminCause(), null);
        assertThat(stored.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(activeSyncJobs).requestCancelForTeardown(workspace.getId(), 55L);
        assertThat(stored.getProviderTeardownRequestedAt()).isNull();
        verify(erasures, never()).erase(any());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldEndARestoredConnectionOfAToolThatNoWorkspaceCanConnectAndSayThatNothingWasErased(CapturedOutput output) {
        var stored = connection(55L, IntegrationKind.FIGMA, new FigmaConfig());
        var recovery = new RestoredConnectionErasure(
                connectionRepository, connectionLifecycle, erasures, tools, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(recovery.disconnectAgain(7L, 55L)).isTrue();
        assertThat(output).contains("ends without an erasure", "kind=FIGMA", "connectionId=55");
        assertThat(stored.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(erasures, never()).erase(any());
    }

    @Test
    void refusesToDisconnectAnIntegrationWithAMissingEraseStrategy() {
        var stored = connectionInState(IntegrationState.ACTIVE);
        assertThatThrownBy(() -> connectionLifecycle.disconnect(stored, adminCause(), null))
                .isInstanceOf(ConnectionModeConflictException.class)
                .hasMessageContaining("turned off on this instance");
        assertThat(stored.getState()).isEqualTo(IntegrationState.ACTIVE);
    }

    @Test
    void shouldEndAccessAndMakeTheErasureDueWithoutErasing() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("xoxb-secret", null), credentialConverter);
        ConnectionStrategy strategy = mock(ConnectionStrategy.class);
        InOrder order = inOrder(connectionRepository, activeSyncJobs, auditRepository, erasures);

        connectionLifecycle.disconnect(connection, adminCause(), strategy);

        // The fence must read the job state under the row lock, or a job could start in the window
        // between the check and the state write.
        order.verify(connectionRepository).acquireLifecycleLock(connection.getId(), workspace.getId());
        order.verify(activeSyncJobs).requestCancelForTeardown(workspace.getId(), connection.getId());
        order.verify(auditRepository).save(any(ConnectionAudit.class));
        order.verify(erasures).recordEnd(workspace.getId(), connection.getId(), NOW, true);
        verify(erasures, never()).erase(any());
        assertThat(connection.getEraseAfter()).isEqualTo(NOW);
        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connection.getCredentialsEncrypted()).isNotNull();
        assertThat(connection.getProviderTeardownRequestedAt()).isEqualTo(NOW);
        verify(eventPublisher).publishEvent(new ProviderTeardownRequested(connection.getId(), workspace.getId()));
        // Conversations drop what the connection made readable when they hear this.
        verify(eventPublisher)
                .publishEvent(new ConnectionLifecycleEvent.Deactivated(connection.getId(), 7L, IntegrationKind.GITHUB));
    }

    /** An admin who disconnects an earlier state must not stop the running sync of the current one. */
    @Test
    void shouldAskNoJobToStopWhenTheCallerRefusesTheLockedConnection() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        ConnectionStrategy strategy = mock(ConnectionStrategy.class);
        var refused = new PreconditionFailedException();

        assertThatThrownBy(() -> connectionLifecycle.disconnect(connection, adminCause(), strategy, locked -> {
                    verify(connectionRepository).acquireLifecycleLock(connection.getId(), workspace.getId());
                    throw refused;
                }))
                .isSameAs(refused);

        verifyNoInteractions(strategy, activeSyncJobs, auditRepository);
        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
    }

    /** A reconnect can also register another webhook, and the caller must learn that the connection changed. */
    @Test
    void shouldLetTheCallerRefuseTheLockedConnectionBeforeItsProviderResourcesAreCompared() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        lenient()
                .doThrow(new TransientDataAccessResourceException("another webhook"))
                .when(resourceRepairs)
                .requireCoordinated(any(), any());
        var refused = new PreconditionFailedException();

        assertThatThrownBy(() -> connectionLifecycle.disconnect(
                        connection, adminCause(), mock(ConnectionStrategy.class), locked -> {
                            throw refused;
                        }))
                .isSameAs(refused);
    }

    @Test
    void disconnect_withActiveSyncRejectsBeforeEndingAccess() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        when(activeSyncJobs.requestCancelForTeardown(workspace.getId(), connection.getId()))
                .thenReturn(Optional.of(99L));
        ConnectionStrategy strategy = mock(ConnectionStrategy.class);

        assertThatThrownBy(() -> connectionLifecycle.disconnect(connection, adminCause(), strategy))
                .isInstanceOf(ConnectionBusyException.class)
                .hasMessageContaining("active sync job 99")
                .hasMessageContaining("Disconnect again");

        verify(erasures, never()).erase(any());
        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        verify(auditRepository, never()).save(any());
        verify(connectionRepository, never()).save(any());
    }

    @Test
    void shouldAskForANewCheckWhenTheCredentialChangedAfterTheProviderRefusedIt() {
        var connection = connectionInState(IntegrationState.ACTIVE);
        var refused = connection.grant();
        connection.setCredentials(null, credentialConverter);

        assertThatThrownBy(() ->
                        connectionLifecycle.uninstallFromProvider(connection, cause("queued"), refused, ERASE_AFTER))
                .isInstanceOf(OptimisticLockingFailureException.class);

        verify(connectionRepository).acquireLifecycleLock(55L, 7L);
        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        verify(connectionRepository, never()).save(any(Connection.class));
    }

    @Test
    void shouldSetTheErasureDateOnceWhenTheProviderRemovedTheInstallation() {
        var connection = connectionInState(IntegrationState.ACTIVE);
        var refused = connection.grant();
        var request = cause("current");

        assertThat(connectionLifecycle.uninstallFromProvider(connection, request, refused, ERASE_AFTER))
                .isTrue();
        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connection.hasCredentials()).isFalse();
        assertThat(connection.getEraseAfter()).isEqualTo(ERASE_AFTER);
        assertThat(connectionLifecycle.uninstallFromProvider(connection, request, refused, ERASE_AFTER.plusSeconds(1)))
                .isFalse();
        assertThat(connection.getEraseAfter()).isEqualTo(ERASE_AFTER);
        verify(erasures).recordEnd(7L, 55L, ERASE_AFTER, false);
        verify(connectionRepository).save(any(Connection.class));
        verify(eventPublisher).publishEvent(new ConnectionLifecycleEvent.Removed(55L, 7L, IntegrationKind.GITHUB));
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
        verify(eventPublisher, never()).publishEvent(any(ProviderTeardownRequested.class));
    }

    @Test
    void shouldRefuseANewConnectionWhileTheErasureOfAnEndedOneIsDue() {
        var ended = removedConnection();
        ended.keepDataUntil(NOW);
        when(connectionRepository.findByWorkspaceId(7L)).thenReturn(List.of(ended));

        assertThatThrownBy(() -> connectionLifecycle.requireNothingToErase(7L, IntegrationKind.GITHUB, "100"))
                .isInstanceOf(ConnectionDataKeptException.class)
                .hasMessageContaining("still erasing")
                // The event of a GitHub installation that meets this waits longer than the few tries of an unknown
                // failure.
                .satisfies(refused ->
                        assertThat(TransientFailures.isTransient(refused)).isTrue());
        // The erasure takes the repositories of the whole workspace, also those of another source control provider.
        assertThatThrownBy(() -> connectionLifecycle.requireNothingToErase(7L, IntegrationKind.GITLAB, "42"))
                .isInstanceOf(ConnectionDataKeptException.class);
        assertThatCode(() -> connectionLifecycle.requireNothingToErase(7L, IntegrationKind.SLACK, "100"))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldLetOnlyTheSameInstanceReturnBeforeTheDate() {
        var ended = removedConnection();
        when(connectionRepository.findByWorkspaceId(7L)).thenReturn(List.of(ended));

        assertThatThrownBy(() -> connectionLifecycle.requireNothingToErase(7L, IntegrationKind.GITHUB, "200"))
                .isInstanceOf(ConnectionDataKeptException.class)
                .hasMessageContaining("Erase now");
        ConnectionFixtures.connect(connectionLifecycle, ended);

        assertThat(ended.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(ended.getEraseAfter()).isNull();
        verify(erasures).recordKept(7L, 55L);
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
        var connection = connectionInState(IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("glpat-secret", null), credentialConverter);

        assertThat(connectionLifecycle.endAgain(connection, cause("restore"), ERASE_AFTER, owed))
                .isTrue();

        verify(resourceRegistrations, times(owed ? 1 : 0)).requestRemoval(connection);
        assertThat(connection.hasCredentials()).isEqualTo(owed);
        assertThat(connection.getProviderTeardownRequestedAt()).isEqualTo(owed ? NOW : null);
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

        connectionLifecycle.disconnectForErasure(connection, cause("purge"));

        assertThat(connection.getEraseAfter()).isNull();
        verify(erasures, never()).erase(any());
    }

    private Connection removedConnection() {
        var connection = connectionInState(IntegrationState.ACTIVE);
        connectionLifecycle.uninstallFromProvider(connection, cause("removed"), connection.grant(), ERASE_AFTER);
        return connection;
    }

    private enum Ending {
        REPLACEMENT,
        REFUSED_CREDENTIAL,
        PROVIDER_REMOVAL,
        DISCONNECT,
        ERASURE
    }

    private boolean endWith(Ending ending, Connection connection, Cause cause, ConnectionGrant refused) {
        return switch (ending) {
            case REPLACEMENT -> connectionLifecycle.replace(connection, cause);
            case REFUSED_CREDENTIAL ->
                connectionLifecycle.uninstallFromProvider(connection, cause, refused, ERASE_AFTER);
            case PROVIDER_REMOVAL -> {
                lenient()
                        .when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(
                                7L, connection.getKind(), "100"))
                        .thenReturn(Optional.of(connection));
                yield connectionLifecycle.record(
                        7L, connection.getKind(), "100", "PROVIDER_UNINSTALLED", "removal", "gone");
            }
            case DISCONNECT -> connectionLifecycle.disconnect(connection, cause, mock(ConnectionStrategy.class));
            case ERASURE -> connectionLifecycle.disconnectForErasure(connection, cause);
        };
    }

    /** A disconnect keeps the credential for the removal at the provider, so only the lifecycle number changes. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldRaiseTheCredentialGenerationOnlyWhenTheEndingDeletesTheCredential(Ending ending) {
        var connection = connectionInState(IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("ghp-secret", null), credentialConverter);
        var before = connection.grant();

        assertThat(endWith(ending, connection, cause("ended"), before)).isTrue();

        var after = connection.grant();
        assertThat(after.lifecycleGeneration()).isEqualTo(before.lifecycleGeneration() + 1);
        assertThat(connection.hasCredentials()).isEqualTo(ending == Ending.DISCONNECT);
        assertThat(after.credentialGeneration())
                .isEqualTo(before.credentialGeneration() + (connection.hasCredentials() ? 0 : 1));
        assertThat(connection.providerRepairWasCaptured()).isEqualTo(connection.hasCredentials());
    }

    /** The caller read the connection before it ended and came back, so its decision is about another lifetime. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldRefuseToEndALaterLifetimeBeforeCancellingASyncOrErasing(Ending ending) {
        var stale = connectionInState(IntegrationState.ACTIVE);
        var current = connectionInState(IntegrationState.ACTIVE);
        ConnectionFixtures.reachState(current, IntegrationState.UNINSTALLED);
        ConnectionFixtures.reachState(current, IntegrationState.ACTIVE);
        var strategy = mock(ConnectionStrategy.class);
        var erase = mock(Runnable.class);
        var request = cause("late");

        assertThatThrownBy(() -> {
                    switch (ending) {
                        case DISCONNECT -> connectionLifecycle.disconnect(stale, request, strategy);
                        case ERASURE -> connectionLifecycle.disconnectForErasure(stale, request, erase);
                        default -> endWith(ending, stale, request, stale.grant());
                    }
                })
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(current.getState()).isEqualTo(IntegrationState.ACTIVE);
        verify(activeSyncJobs, never()).requestCancelForTeardown(anyLong(), anyLong());
        verifyNoInteractions(strategy, erase, erasures);
        verify(auditRepository, never()).save(any());
    }

    @Test
    void shouldTellTheAdaptersThatAConnectionBecameActive() {
        connectionLifecycle.connectNew(newConnection(), automatic("corr-1", "linked"));

        verify(eventPublisher).publishEvent(new ConnectionLifecycleEvent.Activated(55L, 7L, IntegrationKind.GITHUB));
    }

    @Test
    void shouldTellTheAdaptersThatAConnectionEnded() {
        connectionLifecycle.replace(connectionInState(IntegrationState.ACTIVE), cause("corr-2"));

        verify(eventPublisher).publishEvent(new ConnectionLifecycleEvent.Deactivated(55L, 7L, IntegrationKind.GITHUB));
    }

    private Connection connectionInState(IntegrationState state) {
        Connection connection = newConnection();
        ConnectionFixtures.reachState(connection, state);
        return connection;
    }

    private Connection newConnection() {
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, "100", new GitHubAppConfig(100L, null, null));
        // Lifecycle events carry the connection id; persisted rows always have one.
        setId(connection, 55L);
        lenient()
                .when(connectionRepository.findByIdAndWorkspaceId(connection.getId(), workspace.getId()))
                .thenReturn(Optional.of(connection));
        return connection;
    }

    private Connection connection(long id, IntegrationKind kind, ConnectionConfig config) {
        Connection connection =
                new Connection(workspace.getId(), kind, kind.name().toLowerCase(Locale.ROOT), config);
        setId(connection, id);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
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
        var config = new GitHubPatConfig("acme", null);
        Connection named = connection(11L, IntegrationKind.GITHUB, config);
        Connection newer = connection(12L, IntegrationKind.GITHUB, config);
        named.setCredentials(new BearerToken("old", null), credentialConverter);
        newer.setCredentials(new BearerToken("newer", null), credentialConverter);
        lenient()
                .when(connectionRepository.findActive(7L, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(newer));
        var replaceToken = new ReplaceToken(
                connectionRepository,
                resourceRepairs,
                ConnectionFixtures.storeCredential(connectionRepository, credentialConverter));
        ReflectionTestUtils.setField(replaceToken, "entityManager", mock(EntityManager.class));

        assertThat(replaceToken.replace(
                        7L, named.getKind(), new BearerToken("new", null), named.grant(), cause("new-token")))
                .isPresent();

        assertThat(named.credentials(credentialConverter)).contains(new BearerToken("new", null));
        assertThat(newer.credentials(credentialConverter)).contains(new BearerToken("newer", null));
    }

    @Test
    void shouldRefuseToReplaceTheTokenOfAnAppInstallation() {
        Connection app = connection(11L, IntegrationKind.GITHUB, new GitHubAppConfig(100L, null, null));

        var replaceToken = new ReplaceToken(
                connectionRepository,
                mock(ProviderResourceRepairs.class),
                ConnectionFixtures.storeCredential(connectionRepository, credentialConverter));

        assertThatThrownBy(() -> replaceToken.replace(
                        7L, IntegrationKind.GITHUB, new BearerToken("ghp-new", null), app.grant(), cause("new-token")))
                .isInstanceOf(ConnectionModeConflictException.class)
                .hasMessageContaining("uses no stored token");
        verify(connectionRepository, never()).saveAndFlush(any());
    }
}
