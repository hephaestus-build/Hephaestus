package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.provider.ActiveSyncJobFence;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.platform.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.event.AgentContextChangedEvent;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Tag("unit")
class ConnectionServiceTest extends BaseUnitTest {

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

    @Mock
    private ProviderResourceRepairs resourceRepairs;

    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();
    private CredentialBundleConverter credentialConverter;
    private ConnectionService service;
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
        service = new ConnectionService(
                connectionRepository,
                auditRepository,
                credentialConverter,
                eventPublisher,
                activeSyncJobs,
                new CredentialReader(
                        connectionRepository,
                        credentialConverter,
                        transactionManager,
                        new SyncTaskExecutor(),
                        Clock.systemUTC()),
                mock(SourceProviderNamespaces.class),
                Clock.fixed(Instant.parse("2026-11-03T12:00:00Z"), ZoneOffset.UTC),
                resourceRepairs,
                mock(ProviderResourceRegistrations.class),
                new ActiveScmConnections(connectionRepository, mock(CredentialReader.class)),
                journal);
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
    }

    @AfterEach
    void clearSynchronization() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void transition_legalPending_toActive_writesOneAuditRowAndMutatesState() {
        Connection connection = pendingConnection();

        Connection result = service.transition(
                connection,
                new TransitionRequest(
                        IntegrationState.ACTIVE, "INSTALL_BIND", "GITHUB_WEBHOOK", "actor-1", "corr-1", "linked"));

        assertThat(result.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(result.getStateReason()).isEqualTo("linked");

        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getFromState()).isEqualTo(IntegrationState.PENDING);
        assertThat(audit.getValue().getToState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(audit.getValue().getEventType()).isEqualTo("INSTALL_BIND");
        assertThat(audit.getValue().getCorrelationId()).isEqualTo("corr-1");
        verify(connectionRepository).save(connection);
    }

    @Test
    void transition_illegalUninstalledToActive_throwsAndWritesNoAuditRowAndKeepsState() {
        Connection connection = connectionInState(IntegrationState.UNINSTALLED);

        assertThatThrownBy(() -> service.transition(
                        connection,
                        TransitionRequest.byAccount(IntegrationState.ACTIVE, "REVIVE", "ADMIN", 42L, "corr-x", "nope")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot change from")
                .hasMessageContaining("UNINSTALLED")
                .hasMessageContaining("ACTIVE");

        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(auditRepository, never()).save(any());
        verify(connectionRepository, never()).save(any());
    }

    @Test
    void transition_slackOAuthReconnectFromUninstalled_writesAuditRowAndReactivates() {
        Connection connection = new Connection(
                workspace, IntegrationKind.SLACK, "T1", new ConnectionConfig.SlackConfig("T1", "Acme", null, Set.of()));
        setId(connection, 55L);
        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        when(connectionRepository.findByIdAndWorkspaceId(connection.getId(), workspace.getId()))
                .thenReturn(Optional.of(connection));

        Connection result = service.transition(
                connection,
                TransitionRequest.byAccount(
                        IntegrationState.ACTIVE, "OAUTH_COMPLETE", "USER", 42L, "corr-x", "reconnected"));

        assertThat(result.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(result.getStateReason()).isEqualTo("reconnected");

        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getFromState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(audit.getValue().getToState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(audit.getValue().getEventType()).isEqualTo("OAUTH_COMPLETE");
        verify(connectionRepository).save(connection);
    }

    @Test
    void shouldReactivateTheWorkspacesOwnDisconnectedGitHubInstallationWhenAConnectProvesItAgain() {
        Connection connection = connectionInState(IntegrationState.UNINSTALLED);
        when(connectionRepository.findByIdAndWorkspaceId(connection.getId(), workspace.getId()))
                .thenReturn(Optional.of(connection));

        Connection result = service.transition(
                connection,
                TransitionRequest.byAccount(IntegrationState.ACTIVE, "OAUTH_COMPLETE", "USER", 42L, "corr-gh", "acme"));

        assertThat(result.getState()).isEqualTo(IntegrationState.ACTIVE);
    }

    @Test
    void transition_illegalActiveToPending_throwsAndWritesNoAuditRow() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);

        assertThatThrownBy(() -> service.transition(
                        connection,
                        TransitionRequest.byAccount(
                                IntegrationState.PENDING, "REWIND", "ADMIN", 42L, "corr-y", "nope")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ACTIVE")
                .hasMessageContaining("PENDING");

        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        verify(auditRepository, never()).save(any());
        verify(connectionRepository, never()).save(any());
    }

    @Test
    void transition_sameState_isNoOpReturnsSameInstanceNoAuditRow() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);

        Connection result = service.transition(
                connection,
                new TransitionRequest(
                        IntegrationState.ACTIVE, "INSTALL_BIND", "GITHUB_WEBHOOK", "actor-1", "corr-1", "again"));

        // Same-state no-op must NOT overwrite stateReason.
        assertThat(result).isSameAs(connection);
        assertThat(result.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(result.getStateReason()).isNull();
        verify(auditRepository, never()).save(any());
        verify(connectionRepository, never()).save(any());
    }

    @Test
    void transition_staleSnapshotCannotOverwriteStateReadUnderLifecycleLock() {
        Connection stale = pendingConnection();
        Connection authoritative = connectionInState(IntegrationState.UNINSTALLED);
        when(connectionRepository.findByIdAndWorkspaceId(stale.getId(), workspace.getId()))
                .thenReturn(Optional.of(authoritative));

        assertThatThrownBy(() -> service.transition(
                        stale,
                        TransitionRequest.byAccount(
                                IntegrationState.ACTIVE, "REACTIVATE", "ADMIN", 42L, "corr-stale", "stale request")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("UNINSTALLED")
                .hasMessageContaining("ACTIVE");

        assertThat(stale.getState()).isEqualTo(IntegrationState.PENDING);
        assertThat(authoritative.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(auditRepository, never()).save(any());
        verify(connectionRepository, never()).save(any());
    }

    @Test
    void transition_toUninstalled_purgesCredentials() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("ghp-secret", null), credentialConverter);
        connection.markCredentialRotationFailed(Instant.parse("2026-09-03T12:00:00Z"));
        assertThat(connection.getCredentialsEncrypted()).isNotNull();
        assertThat(connection.getCredentialsAlg()).isEqualTo(CredentialBundleConverter.ALGORITHM_TAG);

        Connection result = service.transition(
                connection,
                new TransitionRequest(
                        IntegrationState.UNINSTALLED, "UNINSTALL", "GITHUB_WEBHOOK", "actor-1", "corr-9", "removed"));

        assertThat(result.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(result.getCredentialsEncrypted()).isNull();
        assertThat(result.getCredentialsAlg()).isNull();
        assertThat(result.getCredentialsKeyVersion()).isNull();
        assertThat(result.getCredentialsRotationFailedAt()).isNull();
        // The transition that purged credentials is still audited.
        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getToState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(journal.facts()).as("a transition that erases no local data").isEmpty();
    }

    @Test
    void transition_toUninstalled_clearsProviderWebhookConfig() {
        Connection gitLab = connection(
                56L,
                IntegrationKind.GITLAB,
                new ConnectionConfig.GitLabConfig("https://gitlab.example", 12L, 34L, Set.of(), null));
        Connection outline = connection(
                57L,
                IntegrationKind.OUTLINE,
                new ConnectionConfig.OutlineConfig(
                        "https://outline.example", "subscription-1", "key/route-1", Set.of()));

        service.transition(gitLab, uninstallRequest("gitlab"));
        service.transition(outline, uninstallRequest("outline"));

        var gitLabConfig = (ConnectionConfig.GitLabConfig) gitLab.getConfig();
        assertThat(gitLabConfig.gitlabWebhookId()).isNull();
        assertThat(gitLabConfig.gitlabGroupId()).isEqualTo(12L);
        var outlineConfig = (ConnectionConfig.OutlineConfig) outline.getConfig();
        assertThat(outlineConfig.webhookSubscriptionId()).isNull();
        assertThat(outlineConfig.webhookRoute()).isNull();
        assertThat(outlineConfig.serverUrl()).isEqualTo("https://outline.example");
    }

    @Test
    void findReferenced_resolvesAnExplicitDisconnectedConnection() {
        Connection connection = connection(
                58L, IntegrationKind.SLACK, new ConnectionConfig.SlackConfig("team-1", "Acme", null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        IntegrationRef ref = new IntegrationRef(
                IntegrationKind.SLACK, workspace.getId(), connection.getInstanceKey(), connection.getId());

        assertThat(service.findReferenced(ref)).contains(connection);
    }

    @Test
    void transition_toUninstalled_purgesAuthoritativelyWithoutFencing() {
        // System/vendor-driven uninstall (workspace PURGE, Slack app_uninstalled) is a statement of
        // fact with no one to hand a 409 to and no retry behind it. A background reconcile must
        // never
        // be able to keep credentials on disk, so this path does not consult the sync fence at all.
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("ghp-secret", null), credentialConverter);

        service.transition(
                connection,
                new TransitionRequest(
                        IntegrationState.UNINSTALLED, "WORKSPACE_PURGED", "SYSTEM", "purge", "corr-p", "gone"));

        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
        verify(activeSyncJobs, never()).requestCancelForTeardown(anyLong(), anyLong());
    }

    @Test
    void disconnectsAStoredFigmaConnectionUnderTheJobFenceWithoutProviderTeardown() {
        var stored = connection(55L, IntegrationKind.FIGMA, new ConnectionConfig.FigmaConfig());
        service.disconnect(stored, disconnectRequest(), null);
        assertThat(stored.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(activeSyncJobs).requestCancelForTeardown(workspace.getId(), 55L);
        assertThat(stored.getProviderTeardownRequestedAt()).isNull();
        assertThat(journal.facts()).isEmpty();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void recoveryRecordsWhyItSkipsAStoredFigmaConnection(CapturedOutput output) {
        var stored = connection(55L, IntegrationKind.FIGMA, new ConnectionConfig.FigmaConfig());
        var recovery = new RestoredConnectionErasure(connectionRepository, service, List.of());
        assertThat(recovery.disconnectAgain(7L, 55L)).isFalse();
        assertThat(output).contains("reason=readerOnly", "kind=FIGMA", "connectionId=55");
        assertThat(stored.getState()).isEqualTo(IntegrationState.ACTIVE);
    }

    @Test
    void refusesToDisconnectAnIntegrationWithAMissingEraseStrategy() {
        var stored = connectionInState(IntegrationState.ACTIVE);
        assertThatThrownBy(() -> service.disconnect(stored, disconnectRequest(), null))
                .isInstanceOf(ConnectionModeConflictException.class)
                .hasMessageContaining("turned off on this instance");
        assertThat(stored.getState()).isEqualTo(IntegrationState.ACTIVE);
    }

    @Test
    void disconnect_erasesUnderTheFenceAndKeepsTheFootprintForTheProviderTeardown() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("xoxb-secret", null), credentialConverter);
        ConnectionStrategy strategy = mock(ConnectionStrategy.class);
        IntegrationRef ref = new IntegrationRef(IntegrationKind.GITHUB, workspace.getId(), "100", connection.getId());
        InOrder order = inOrder(connectionRepository, activeSyncJobs, strategy, auditRepository);

        service.disconnect(connection, disconnectRequest(), strategy);

        // The fence must read the job state under the row lock, or a job could start in the window
        // between the check and the state write.
        order.verify(connectionRepository).acquireLifecycleLock(connection.getId(), workspace.getId());
        order.verify(activeSyncJobs).requestCancelForTeardown(workspace.getId(), connection.getId());
        order.verify(strategy).eraseLocalData(ref);
        order.verify(auditRepository).save(any(ConnectionAudit.class));
        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connection.getCredentialsEncrypted()).isNotNull();
        assertThat(connection.getProviderTeardownRequestedAt()).isEqualTo(Instant.parse("2026-11-03T12:00:00Z"));
        verify(eventPublisher)
                .publishEvent(new ProviderTeardownRequested(
                        connection.getId(), workspace.getId(), connection.getCredentialsGeneration()));
        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.CONNECTION_ERASED, Map.of("workspaceId", 7L, "connectionId", 55L)));
        // Running Hephaestus turns may hold what the connection made readable.
        verify(eventPublisher).publishEvent(new AgentContextChangedEvent(7L));
    }

    @Test
    void shouldEraseNothingWhenTheConnectionWasNeverActive() {
        Connection connection = pendingConnection();
        ConnectionStrategy strategy = mock(ConnectionStrategy.class);

        service.disconnect(connection, disconnectRequest(), strategy);

        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(strategy, never()).eraseLocalData(any());
        assertThat(journal.facts()).isEmpty();
    }

    @Test
    void disconnect_eraseFails_propagatesBeforeTouchingTheProviderOrTheConnection() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("xoxb-secret", null), credentialConverter);
        ConnectionStrategy strategy = mock(ConnectionStrategy.class);
        doThrow(new QueryTimeoutException("statement timeout erasing workspace mirror"))
                .when(strategy)
                .eraseLocalData(any());

        assertThatThrownBy(() -> service.disconnect(connection, disconnectRequest(), strategy))
                .isInstanceOf(QueryTimeoutException.class);

        verify(eventPublisher, never()).publishEvent(any(ProviderTeardownRequested.class));
        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(connection.getCredentialsEncrypted()).isNotNull();
        verify(auditRepository, never()).save(any());
    }

    /** An admin who disconnects an earlier state must not stop the running sync of the current one. */
    @Test
    void shouldAskNoJobToStopWhenTheCallerRefusesTheLockedConnection() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        ConnectionStrategy strategy = mock(ConnectionStrategy.class);
        var refused = new PreconditionFailedException();

        assertThatThrownBy(() -> service.disconnect(connection, disconnectRequest(), strategy, locked -> {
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

        assertThatThrownBy(() ->
                        service.disconnect(connection, disconnectRequest(), mock(ConnectionStrategy.class), locked -> {
                            throw refused;
                        }))
                .isSameAs(refused);
    }

    @Test
    void disconnect_withActiveSyncRejectsBeforeErasing() {
        Connection connection = connectionInState(IntegrationState.ACTIVE);
        when(activeSyncJobs.requestCancelForTeardown(workspace.getId(), connection.getId()))
                .thenReturn(Optional.of(99L));
        ConnectionStrategy strategy = mock(ConnectionStrategy.class);

        assertThatThrownBy(() -> service.disconnect(connection, disconnectRequest(), strategy))
                .isInstanceOf(ConnectionBusyException.class)
                .hasMessageContaining("active sync job 99")
                .hasMessageContaining("Disconnect again");

        verifyNoInteractions(strategy);
        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        verify(auditRepository, never()).save(any());
        verify(connectionRepository, never()).save(any());
    }

    @Test
    void transition_duplicateCorrelationId_shortCircuitsWithoutMutatingState() {
        Connection connection = pendingConnection();
        // A recorded delivery is found under the lifecycle lock, before any state or erasure write.
        when(auditRepository.containsEvent(55L, 7L, "INSTALL_BIND", "corr-dup")).thenReturn(true);

        Connection result = service.transition(
                connection,
                new TransitionRequest(
                        IntegrationState.ACTIVE, "INSTALL_BIND", "GITHUB_WEBHOOK", "actor-1", "corr-dup", "linked"));

        assertThat(result).isSameAs(connection);
        assertThat(result.getState()).isEqualTo(IntegrationState.PENDING);
        verify(connectionRepository, never()).save(any());
    }

    @Test
    void shouldRejectAnUnverifiedReconnectBeforeCancellationOrAuditWrites() {
        var connection = connectionInState(IntegrationState.UNINSTALLED);
        long generation = connection.getLifecycleGeneration();
        assertThatThrownBy(() -> service.transition(
                        connection,
                        new TransitionRequest(IntegrationState.ACTIVE, "UNVERIFIED", "SYSTEM", null, "invalid", "no")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(connection.getLifecycleGeneration()).isEqualTo(generation);
        verify(auditRepository, never()).save(any());
        verify(activeSyncJobs, never()).requestCancelForTeardown(anyLong(), anyLong());
        verify(connectionRepository, never()).save(any());
    }

    @Test
    void shouldAskForANewCheckWhenTheCredentialChangedAfterTheProviderRefusedIt() {
        var connection = connectionInState(IntegrationState.ACTIVE);
        var refused = connection.grant();
        connection.setCredentials(null, credentialConverter);

        assertThatThrownBy(() -> service.uninstallFromProvider(connection, uninstallRequest("queued"), refused))
                .isInstanceOf(OptimisticLockingFailureException.class);

        verify(connectionRepository).acquireLifecycleLock(55L, 7L);
        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        verify(connectionRepository, never()).save(any(Connection.class));
    }

    @Test
    void aReplayedUninstallCannotAuthorizeCleanupAfterReconnect() {
        var connection = connectionInState(IntegrationState.ACTIVE);
        when(auditRepository.containsEvent(55L, 7L, "UNINSTALL", "again")).thenReturn(true);

        assertThat(service.uninstallFromProvider(connection, uninstallRequest("again"), connection.grant()))
                .isEmpty();

        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        verify(connectionRepository, never()).save(any(Connection.class));
    }

    @Test
    void authorizesLocalCleanupOnlyOnceForTheCurrentInstallation() {
        var connection = connectionInState(IntegrationState.ACTIVE);
        var refused = connection.grant();
        var request = uninstallRequest("current");

        assertThat(service.uninstallFromProvider(connection, request, refused)).contains(connection);
        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(service.uninstallFromProvider(connection, request, refused)).isEmpty();
        verify(connectionRepository).save(any(Connection.class));
    }

    private enum Ending {
        TRANSITION,
        PROVIDER_REMOVAL,
        DISCONNECT,
        ERASURE
    }

    /** So a check of the credential generation alone also refuses a connection that ended and came back. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldRaiseTheCredentialGenerationWhenAnActiveConnectionEnds(Ending ending) {
        var connection = connectionInState(IntegrationState.ACTIVE);
        var before = connection.grant();
        var request = uninstallRequest("ended");

        var ended = switch (ending) {
            case TRANSITION -> service.transition(connection, request);
            case PROVIDER_REMOVAL ->
                service.uninstallFromProvider(connection, request, before).orElseThrow();
            case DISCONNECT -> service.disconnect(connection, request, mock(ConnectionStrategy.class));
            case ERASURE -> service.disconnectForErasure(connection, request, null);
        };

        assertThat(ended.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(ended.grant().credentialGeneration()).isGreaterThan(before.credentialGeneration());
    }

    @Test
    void shouldSkipARecordedAdminDisconnectBeforeCancellingAnActiveSyncOrErasing() {
        var connection = connectionInState(IntegrationState.ACTIVE);
        var strategy = mock(ConnectionStrategy.class);
        lenient()
                .when(activeSyncJobs.requestCancelForTeardown(workspace.getId(), connection.getId()))
                .thenReturn(Optional.of(99L));
        when(auditRepository.containsEvent(connection.getId(), workspace.getId(), "DISCONNECT", "recorded"))
                .thenReturn(true);
        var request = new TransitionRequest(
                IntegrationState.UNINSTALLED, "DISCONNECT", "SYSTEM", null, "recorded", "ignored");
        assertThat(service.disconnect(connection, request, strategy)).isSameAs(connection);
        verify(activeSyncJobs, never()).requestCancelForTeardown(anyLong(), anyLong());
        verifyNoInteractions(strategy);
        verify(auditRepository, never()).save(any());
        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(journal.facts()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldRefuseOAuthReconnectForAProviderWithoutThatAuthority(IntegrationKind kind) {
        ConnectionConfig config = kind == IntegrationKind.GITLAB
                ? new ConnectionConfig.GitLabConfig("https://gitlab.example", 42L, null, Set.of(), null)
                : new ConnectionConfig.OutlineConfig("https://outline.example", null, null, Set.of());
        var connection = connection(71L, kind, config);
        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        long generation = connection.getLifecycleGeneration();
        assertThatThrownBy(() -> service.transition(
                        connection,
                        new TransitionRequest(
                                IntegrationState.ACTIVE, "OAUTH_COMPLETE", "SYSTEM", null, "unsupported", "ignored")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(connection.getLifecycleGeneration()).isEqualTo(generation);
        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(auditRepository, never()).save(any());
        verify(connectionRepository, never()).save(any());
    }

    // Every consumed delivery resolves one subscription by its indexed id without scanning the fleet.
    @Nested
    class FindOutlineSubscription {

        /**
         * A hand-rolled stub, not a Mockito mock: the projections are constructed inside the
         * argument list of the outer {@code when(...)}, and a nested {@code when()} there trips
         * {@code UnfinishedStubbingException}.
         */
        private ConnectionRepository.OutlineSubscriptionProjection projection(
                Long workspaceId, @Nullable String route) {
            return new ConnectionRepository.OutlineSubscriptionProjection() {
                @Override
                public Long getWorkspaceId() {
                    return workspaceId;
                }

                @Override
                public String getServerUrl() {
                    return "https://wiki.example.com";
                }

                @Override
                public @Nullable String getRoute() {
                    return route;
                }
            };
        }

        @Test
        void resolvesTheMatchingSubscriptionToItsWorkspaceAndRoute() {
            when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-b"))
                    .thenReturn(List.of(projection(2L, "key/route-b")));

            var resolved = service.findOutlineSubscription("sub-b");

            assertThat(resolved).isPresent();
            assertThat(resolved.get().workspaceId()).isEqualTo(2L);
            assertThat(resolved.get().serverUrl()).isEqualTo("https://wiki.example.com");
            assertThat(resolved.get().route()).isEqualTo("key/route-b");
        }

        @Test
        void resolvesWithASingleIndexedLookupAndNeverEnumeratesTheFleet() {
            when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-b"))
                    .thenReturn(List.of(projection(2L, "key/route-b")));

            service.findOutlineSubscription("sub-b");

            verify(connectionRepository, times(1)).findOutlineSubscriptionsBySubscriptionId("sub-b");
            // Never the 1+N amplifier: fleet enumeration + a per-workspace config fetch.
            verify(connectionRepository, never()).findWorkspaceIdsByKindAndState(any(), any());
            verify(connectionRepository, never())
                    .findFirstByWorkspaceIdAndKindAndStateOrderByCreatedAtDesc(anyLong(), any(), any());
        }

        @Test
        void aForgedSubscriptionIdResolvesToNoRoute() {
            when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("forged"))
                    .thenReturn(List.of());

            assertThat(service.findOutlineSubscription("forged")).isEmpty();
        }

        @Test
        void aDeliveryForWorkspaceANeverSelectsWorkspaceBsRoute() {
            when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-a"))
                    .thenReturn(List.of(projection(1L, "key/route-a")));
            when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-b"))
                    .thenReturn(List.of(projection(2L, "key/route-b")));

            var a = service.findOutlineSubscription("sub-a").orElseThrow();
            var b = service.findOutlineSubscription("sub-b").orElseThrow();

            assertThat(a.workspaceId()).isEqualTo(1L);
            assertThat(a.route()).isEqualTo("key/route-a");
            assertThat(b.workspaceId()).isEqualTo(2L);
            assertThat(b.route()).isEqualTo("key/route-b");
        }

        @Test
        void failsClosedWhenTwoActiveConnectionsClaimTheSameSubscriptionId() {
            when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-dup"))
                    .thenReturn(List.of(projection(1L, "key/route-a"), projection(2L, "key/route-b")));

            assertThat(service.findOutlineSubscription("sub-dup")).isEmpty();
        }

        @Test
        void isEmptyWhenTheSubscriptionMatchesButNoRouteIsStored() {
            when(connectionRepository.findOutlineSubscriptionsBySubscriptionId("sub-a"))
                    .thenReturn(List.of(projection(1L, null)));

            assertThat(service.findOutlineSubscription("sub-a")).isEmpty();
        }

        @Test
        void isEmptyForABlankSubscriptionWithoutTouchingTheDatabase() {
            assertThat(service.findOutlineSubscription(null)).isEmpty();
            assertThat(service.findOutlineSubscription("  ")).isEmpty();

            verify(connectionRepository, never()).findOutlineSubscriptionsBySubscriptionId(any());
        }
    }

    /**
     * The lifecycle-event seam: {@code transition} signals genuine ACTIVE-boundary crossings to
     * vendor adapters and stays silent on no-ops and idempotent replays.
     */
    @Nested
    class LifecycleEvents {

        @Test
        void transitionToActive_publishesActivated() {
            Connection connection = pendingConnection();

            service.transition(
                    connection,
                    new TransitionRequest(
                            IntegrationState.ACTIVE, "INSTALL_BIND", "SYSTEM", "actor-1", "corr-1", "linked"));

            verify(eventPublisher)
                    .publishEvent(new ConnectionLifecycleEvent.Activated(55L, 7L, IntegrationKind.GITHUB));
        }

        @Test
        void transitionActiveToUninstalled_publishesDeactivated() {
            Connection connection = connectionInState(IntegrationState.ACTIVE);

            service.transition(
                    connection,
                    TransitionRequest.byAccount(
                            IntegrationState.UNINSTALLED, "UNINSTALL", "ADMIN", 42L, "corr-2", "gone"));

            verify(eventPublisher)
                    .publishEvent(new ConnectionLifecycleEvent.Deactivated(55L, 7L, IntegrationKind.GITHUB));
        }

        @Test
        void sameStateNoOp_publishesNothing() {
            Connection connection = connectionInState(IntegrationState.ACTIVE);

            service.transition(
                    connection,
                    new TransitionRequest(
                            IntegrationState.ACTIVE, "INSTALL_BIND", "SYSTEM", "actor-1", "corr-3", "again"));

            verifyNoInteractions(eventPublisher);
        }

        @Test
        void duplicateCorrelationId_publishesNothing() {
            Connection connection = pendingConnection();
            when(auditRepository.containsEvent(55L, 7L, "INSTALL_BIND", "corr-dup"))
                    .thenReturn(true);

            service.transition(
                    connection,
                    new TransitionRequest(
                            IntegrationState.ACTIVE, "INSTALL_BIND", "SYSTEM", "actor-1", "corr-dup", "linked"));

            verifyNoInteractions(eventPublisher);
        }
    }

    private Connection pendingConnection() {
        return connectionInState(IntegrationState.PENDING);
    }

    private Connection connectionInState(IntegrationState state) {
        Connection connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "100",
                new ConnectionConfig.GitHubAppConfig(100L, null, null, Set.of()));
        // Lifecycle events carry the connection id; persisted rows always have one.
        setId(connection, 55L);
        ConnectionFixtures.reachState(connection, state);
        lenient()
                .when(connectionRepository.findByIdAndWorkspaceId(connection.getId(), workspace.getId()))
                .thenReturn(Optional.of(connection));
        return connection;
    }

    private Connection connection(long id, IntegrationKind kind, ConnectionConfig config) {
        Connection connection = new Connection(workspace, kind, kind.name().toLowerCase(Locale.ROOT), config);
        setId(connection, id);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        lenient()
                .when(connectionRepository.findByIdAndWorkspaceId(connection.getId(), workspace.getId()))
                .thenReturn(Optional.of(connection));
        return connection;
    }

    private static TransitionRequest uninstallRequest(String correlationId) {
        return new TransitionRequest(
                IntegrationState.UNINSTALLED, "UNINSTALL", "SYSTEM", "system", correlationId, "removed");
    }

    private static TransitionRequest disconnectRequest() {
        return TransitionRequest.byAccount(
                IntegrationState.UNINSTALLED, "DISCONNECT", "ADMIN", 42L, "corr-disconnect", "removed");
    }

    private static void setId(Connection connection, long id) {
        ReflectionTestUtils.setField(connection, "id", id);
    }

    /** A workspace can still have two connections of one kind, and the provider answered for the named one. */
    @Test
    void shouldReplaceTheTokenOfTheNamedConnectionWhenAnotherOneIsNewer() {
        var config = new ConnectionConfig.GitHubPatConfig("acme", null, Set.of());
        Connection named = connection(11L, IntegrationKind.GITHUB, config);
        Connection newer = connection(12L, IntegrationKind.GITHUB, config);
        named.setCredentials(new BearerToken("old", null), credentialConverter);
        newer.setCredentials(new BearerToken("newer", null), credentialConverter);
        lenient()
                .when(connectionRepository.findActive(7L, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(newer));
        ReflectionTestUtils.setField(service, "entityManager", mock(EntityManager.class));

        assertThat(service.rotateBearerToken(7L, named.getKind(), new BearerToken("new", null), named.grant()))
                .isPresent();

        assertThat(named.credentials(credentialConverter)).contains(new BearerToken("new", null));
        assertThat(newer.credentials(credentialConverter)).contains(new BearerToken("newer", null));
    }

    @Test
    void shouldRefuseToReplaceTheTokenOfAnAppInstallation() {
        Connection app = new Connection(
                TestEntities.workspace(7L),
                IntegrationKind.GITHUB,
                "acme",
                new ConnectionConfig.GitHubAppConfig(100L, null, null, Set.of()));
        when(connectionRepository.findActive(7L, IntegrationKind.GITHUB)).thenReturn(Optional.of(app));

        assertThatThrownBy(() ->
                        service.rotateBearerToken(7L, IntegrationKind.GITHUB, new BearerToken("ghp-new", null), null))
                .isInstanceOf(ConnectionModeConflictException.class)
                .hasMessageContaining("App installation");
        verify(connectionRepository, never()).save(any());
    }
}
