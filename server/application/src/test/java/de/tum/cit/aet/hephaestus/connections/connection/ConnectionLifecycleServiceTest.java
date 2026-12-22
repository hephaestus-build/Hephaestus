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
import de.tum.cit.aet.hephaestus.connections.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAudit;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.figma.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.removal.ConnectionResources;
import de.tum.cit.aet.hephaestus.connections.removal.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.connections.removal.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationCatalog;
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
    private PlatformTransactionManager transactionManager;

    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");
    private static final Instant ERASE_AFTER = Instant.parse("2026-11-10T12:00:00Z");

    @Mock
    private ProviderResourceOperations resourceOperations;

    @Mock
    private ProviderResourceRegistrations resourceRegistrations;

    private final ConnectionErasures erasures = mock(ConnectionErasures.class);
    private CredentialBundleConverter credentialConverter;
    private ConnectionLifecycle connectionLifecycle;
    private final IntegrationCatalog.Registered tools = mock(IntegrationCatalog.Registered.class);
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
        // Provider removal runs through a TransactionTemplate over this manager; a stub status is
        // enough to let the template execute, and it lets us assert the propagation it asked for.
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        connectionLifecycle = new ConnectionLifecycle(
                connectionRepository,
                auditRepository,
                credentialConverter,
                eventPublisher,
                mock(SourceProviderNamespaces.class),
                Clock.fixed(NOW, ZoneOffset.UTC),
                mock(ConnectionResources.class),
                resourceOperations,
                resourceRegistrations,
                erasures,
                tools);
        // This build cannot connect Figma. A stored connection of it can still end.
        lenient().when(tools.connectableKinds()).thenReturn(EnumSet.complementOf(EnumSet.of(IntegrationKind.FIGMA)));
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

        assertThat(result.getState()).isEqualTo(ConnectionState.ACTIVE);

        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getFromState())
                .as("a new connection had no state")
                .isNull();
        assertThat(audit.getValue().getToState()).isEqualTo(ConnectionState.ACTIVE);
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
        assertThat(audit.getValue().getFromState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(audit.getValue().getToState()).isEqualTo(ConnectionState.ACTIVE);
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
                new ConnectInitiation.ReconnectSource(new BearerToken("new", null), connection.getId()),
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
        verify(resourceOperations).requireAdoptableChange(connection, config, null);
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

        assertThat(connectionLifecycle.replace(connection, cause("corr-9"))).isTrue();

        assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
        assertThat(connection.getCredentialsAlg()).isNull();
        assertThat(connection.getCredentialsKeyVersion()).isNull();
        assertThat(connection.getCredentialsReencryptionFailedAt()).isNull();
        ArgumentCaptor<ConnectionAudit> audit = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().getToState()).isEqualTo(ConnectionState.DISCONNECTED);
        verify(erasures, never()).erase(any());
    }

    /** The webhooks of an admin's disconnect stay until {@link ConnectionProviderRemoval} removed them at the provider. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldForgetTheHooksOnlyWhenTheEndingDoesNotWaitForTheProvider(Ending ending) {
        Connection connection = connectionInState(ConnectionState.ACTIVE);

        endWith(ending, connection, cause("hooks"), connection.fencingToken());

        verify(resourceRegistrations, times(ending == Ending.DISCONNECT ? 0 : 1))
                .forgetHooks(connection);
    }

    @Test
    void shouldFindTheReferencedConnectionByItsIdAfterItEnded() {
        Connection connection = connection(58L, IntegrationKind.SLACK, new SlackConfig("team-1", "Acme", null));
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        WorkspaceConnectionRef ref = connection.toRef();

        var connections = new ConnectionService(connectionRepository, mock(CredentialReader.class));

        assertThat(connections.findReferenced(ref)).contains(connection);
        assertThat(connections.findReferenced(new WorkspaceConnectionRef(
                        IntegrationKind.OUTLINE, workspace.getId(), ref.providerAccountId(), ref.connectionId())))
                .isEmpty();
        verify(connectionRepository, never()).findActive(anyLong(), any());
        verify(connectionRepository, never()).findByProviderAccount(anyLong(), any(), any());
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
        verify(eventPublisher).publishEvent(new ConnectionLifecycleEvent.Deactivated(55L, 7L, IntegrationKind.GITHUB));
    }

    /** One order of locks for every ending, so none of them can deadlock with a sync start. */
    @ParameterizedTest
    @EnumSource(Ending.class)
    void shouldLockTheWorkspaceAndItsProviderResourcesBeforeTheConnection(Ending ending) {
        Connection connection = connectionInState(ConnectionState.ACTIVE);

        endWith(ending, connection, cause("order"), connection.fencingToken());

        var order = inOrder(resourceOperations, connectionRepository);
        order.verify(resourceOperations).coordinateEnding(eq(7L), any());
        order.verify(connectionRepository).acquireLifecycleLock(55L, 7L);
    }

    @Test
    void disconnectsAStoredFigmaConnectionWithoutProviderRemoval() {
        var stored = connection(55L, IntegrationKind.FIGMA, new FigmaConfig(null));
        connectionLifecycle.disconnect(stored, adminCause(), null);
        assertThat(stored.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(stored.getProviderRemovalRequestedAt()).isNull();
        verify(erasures, never()).erase(any());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldEndARestoredConnectionOfAToolThatNoWorkspaceCanConnectAndSayThatNothingWasErased(CapturedOutput output) {
        var stored = connection(55L, IntegrationKind.FIGMA, new FigmaConfig(null));
        var recovery = new RestoredConnectionErasure(
                connectionRepository, connectionLifecycle, erasures, tools, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(recovery.disconnectAgain(7L, 55L)).isTrue();
        assertThat(output).contains("ends without an erasure", "kind=FIGMA", "connectionId=55");
        assertThat(stored.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        verify(erasures, never()).erase(any());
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
        assertThat(connection.getProviderRemovalRequestedAt()).isEqualTo(NOW);
        verify(eventPublisher)
                .publishEvent(new ConnectionProviderRemovalRequested(connection.getId(), workspace.getId()));
        // Conversations drop what the connection made readable when they hear this, and a running sync stops.
        verify(eventPublisher)
                .publishEvent(new ConnectionLifecycleEvent.Deactivated(connection.getId(), 7L, IntegrationKind.GITHUB));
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
                .when(resourceOperations)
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

        assertThatThrownBy(() ->
                        connectionLifecycle.uninstallFromProvider(connection, cause("queued"), refused, ERASE_AFTER))
                .isInstanceOf(OptimisticLockingFailureException.class);

        verify(connectionRepository).acquireLifecycleLock(55L, 7L);
        assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
        verify(connectionRepository, never()).save(any(Connection.class));
    }

    @Test
    void shouldSetTheErasureDateOnceWhenTheProviderRemovedTheInstallation() {
        var connection = connectionInState(ConnectionState.ACTIVE);
        var refused = connection.fencingToken();
        var request = cause("current");

        assertThat(connectionLifecycle.uninstallFromProvider(connection, request, refused, ERASE_AFTER))
                .isTrue();
        assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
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
        verify(eventPublisher, never()).publishEvent(any(ConnectionProviderRemovalRequested.class));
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

        assertThat(ended.getState()).isEqualTo(ConnectionState.ACTIVE);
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
        var connection = connectionInState(ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("glpat-secret", null), credentialConverter);

        assertThat(connectionLifecycle.endAgain(connection, cause("restore"), ERASE_AFTER, owed))
                .isTrue();

        verify(resourceRegistrations, times(owed ? 1 : 0)).requestRemoval(connection);
        assertThat(connection.hasCredentials()).isEqualTo(owed);
        assertThat(connection.getProviderRemovalRequestedAt()).isEqualTo(owed ? NOW : null);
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
        var connection = connectionInState(ConnectionState.ACTIVE);
        connectionLifecycle.uninstallFromProvider(connection, cause("removed"), connection.fencingToken(), ERASE_AFTER);
        return connection;
    }

    private enum Ending {
        REPLACEMENT,
        REFUSED_CREDENTIAL,
        PROVIDER_REMOVAL,
        DISCONNECT,
        ERASURE
    }

    private boolean endWith(Ending ending, Connection connection, Cause cause, ConnectionFencingToken refused) {
        return switch (ending) {
            case REPLACEMENT -> connectionLifecycle.replace(connection, cause);
            case REFUSED_CREDENTIAL ->
                connectionLifecycle.uninstallFromProvider(connection, cause, refused, ERASE_AFTER);
            case PROVIDER_REMOVAL -> {
                lenient()
                        .when(connectionRepository.findByProviderAccount(7L, connection.getKind(), "100"))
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
        connectionLifecycle.connectNew(newConnection(), automatic("corr-1", "linked"));

        verify(eventPublisher).publishEvent(new ConnectionLifecycleEvent.Activated(55L, 7L, IntegrationKind.GITHUB));
    }

    @Test
    void shouldTellTheAdaptersThatAConnectionEnded() {
        connectionLifecycle.replace(connectionInState(ConnectionState.ACTIVE), cause("corr-2"));

        verify(eventPublisher).publishEvent(new ConnectionLifecycleEvent.Deactivated(55L, 7L, IntegrationKind.GITHUB));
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
                resourceOperations,
                ConnectionFixtures.storeCredential(connectionRepository, credentialConverter));
        ReflectionTestUtils.setField(replaceToken, "entityManager", mock(EntityManager.class));

        assertThat(replaceToken.replace(
                        7L, named.getKind(), new BearerToken("new", null), named.fencingToken(), cause("new-token")))
                .isPresent();

        assertThat(named.credentials(credentialConverter)).contains(new BearerToken("new", null));
        assertThat(newer.credentials(credentialConverter)).contains(new BearerToken("newer", null));
    }

    @Test
    void shouldRefuseToReplaceTheTokenOfAnAppInstallation() {
        Connection app = connection(11L, IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));

        var replaceToken = new ReplaceToken(
                connectionRepository,
                mock(ProviderResourceOperations.class),
                ConnectionFixtures.storeCredential(connectionRepository, credentialConverter));

        assertThatThrownBy(() -> replaceToken.replace(
                        7L,
                        IntegrationKind.GITHUB,
                        new BearerToken("ghp-new", null),
                        app.fencingToken(),
                        cause("new-token")))
                .isInstanceOf(ConnectionModeConflictException.class)
                .hasMessageContaining("uses no stored token");
        verify(connectionRepository, never()).saveAndFlush(any());
    }
}
