package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.TestTool;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.RedirectConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.hibernate.exception.ConstraintViolationException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

@Tag("unit")
class ConnectionCompletionTest extends BaseUnitTest {

    @Mock
    private ConnectionRepository connectionRepository;

    @Mock
    private ConnectionLifecycle connectionLifecycle;

    @Mock
    private Workspaces workspaces;

    @Mock
    private WorkspaceRoots workspaceRoots;

    @Mock
    private CredentialBundleConverter credentialBundleConverter;

    @Mock
    private MemberLocks memberLocks;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private ProviderResourceRegistrations registrations;

    @Mock
    private SourceProviderNamespaces namespaces;

    @Mock
    private RedirectConnectionStrategy slack;

    /** No production adapter of this kind serves a callback, so its answers can only come from here. */
    @Mock
    private RedirectConnectionStrategy figma;

    @Mock
    private RedirectConnectionStrategy quillroom;

    private ConnectionCompletion service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        lenient()
                .when(registrations.prepareCredentialCompletion(any(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));

        lenient().when(memberLocks.holdAdmin(anyLong(), anyLong())).thenReturn(true);

        lenient().when(connectionRepository.saveAndFlush(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(slack.kind()).thenReturn(IntegrationKind.SLACK);
        lenient().when(slack.complete(anyLong(), any(), any())).thenCallRealMethod();
        when(figma.kind()).thenReturn(IntegrationKind.FIGMA);
        lenient().when(figma.complete(anyLong(), any(), any())).thenCallRealMethod();
        lenient().when(figma.instanceNoun()).thenReturn("Figma team");
        when(quillroom.kind()).thenReturn(QuillroomConnection.KIND);
        service = new ConnectionCompletion(
                connectionRepository,
                connectionLifecycle,
                workspaces,
                workspaceRoots,
                memberLocks,
                ConnectionFixtures.storeCredential(connectionRepository, credentialBundleConverter),
                new ConnectedElsewhere(connectionRepository),
                new ConnectAttempts(connectionRepository),
                transactionManager,
                registrations,
                namespaces,
                List.of(slack, figma, quillroom));
    }

    @Test
    @DisplayName("completeConnection keeps the provider account on a new row + transitions ACTIVE"
            + " with the captured actorRef")
    void complete_stampsProviderAccountIdAndTransitions() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        ConnectFinalization.Completed completed = new ConnectFinalization.Completed(
                "T123", new BearerToken("xoxb", null), "Acme", new SlackConfig("T123", "Acme", null));
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> {
                    Connection c = inv.getArgument(0);
                    ConnectionFixtures.reachState(c, ConnectionState.ACTIVE);
                    return c;
                });
        when(credentialBundleConverter.encrypt(any(), any())).thenReturn(new byte[] {0x02, 1, 2, 3});

        Connection result = service.completeConnection(unconnected, completed, 42L);

        assertThat(result.getProviderAccountId()).isEqualTo("T123");
        assertThat(result.getDisplayName()).isEqualTo("Acme");
        assertThat(result.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(result.getCredentialsAlg()).isEqualTo("aesgcm-v2");

        // The copy fence comes before the connection row that the completion locks (ProviderSyncLocks).
        var order = inOrder(namespaces, slack, workspaceRoots, memberLocks, registrations, connectionLifecycle);
        order.verify(namespaces).holdBeforeConnection();
        order.verify(slack).complete(eq(42L), eq(completed), any());
        // The role is asked under the workspace row, which each role change locks first.
        order.verify(workspaceRoots).beginConnection(42L);
        order.verify(memberLocks).holdAdmin(42L, 42L);
        order.verify(registrations).prepareCredentialCompletion(any(), any(), any());
        order.verify(connectionLifecycle).connect(unconnected, completed, 42L);
    }

    @Test
    void shouldChangeNoConnectionWhenTheAccountMayNoLongerConnect() {
        Connection active = newConnection(8L, 42L, IntegrationKind.SLACK, "T1", ConnectionState.ACTIVE);
        when(memberLocks.holdAdmin(42L, 5L)).thenReturn(false);

        assertThatThrownBy(() -> service.completeConnection(active, slackCompletion(), 5L))
                .isInstanceOf(AccessForbiddenException.class);

        verify(registrations, never()).prepareCredentialCompletion(any(), any(), any());
        verify(connectionRepository, never()).saveAndFlush(any());
        verify(connectionLifecycle, never()).connect(any(), any(ConnectFinalization.Completed.class), anyLong());
    }

    @Test
    void complete_conflictingProviderAccountId_throws() {
        Connection existing = newConnection(7L, 42L, IntegrationKind.SLACK, "T_ORIG", ConnectionState.ACTIVE);
        ConnectFinalization.Completed completed =
                new ConnectFinalization.Completed("T_NEW", new BearerToken("t", null), "Renamed");
        assertThatThrownBy(() -> service.completeConnection(existing, completed, 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Disconnect the current connection");
    }

    @Test
    void complete_slackTeamAlreadyActiveInSameWorkspace_refreshesActiveConnection() {
        Connection active = newConnection(8L, 42L, IntegrationKind.SLACK, "T1", ConnectionState.ACTIVE);
        ConnectFinalization.Completed completed =
                new ConnectFinalization.Completed("T1", new BearerToken("new-token", null), "Acme");
        givenActiveSlackTeam(active);
        when(connectionRepository.findByProviderAccount(42L, IntegrationKind.SLACK, "T1"))
                .thenReturn(Optional.of(active));
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(credentialBundleConverter.encrypt(any(), any())).thenReturn(new byte[] {0x02, 4, 5, 6});

        Connection result = service.completeConnection(active, completed, 42L);

        assertThat(result).isSameAs(active);
        assertThat(active.getDisplayName()).isEqualTo("Acme");
        assertThat(active.getCredentialsAlg()).isEqualTo("aesgcm-v2");
        verify(connectionRepository).saveAndFlush(active);
        verify(connectionRepository, never()).delete(any(Connection.class));
        verify(connectionLifecycle).connect(active, completed, 42L);
    }

    @Test
    void complete_firstSlackConnect_takesTheProviderDefaults() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(credentialBundleConverter.encrypt(any(), any())).thenReturn(new byte[] {0x02, 4, 5, 6});

        service.completeConnection(unconnected, slackCompletion(), 42L);

        assertThat(unconnected.getConfig()).isEqualTo(new SlackConfig("T1", "Acme", null));
    }

    @Test
    void shouldStoreTheDeclarationForAFirstCallbackThatCarriesOnlyTheKey() {
        when(quillroom.complete(anyLong(), any(), any())).thenCallRealMethod();
        when(connectionRepository.save(any(Connection.class))).thenAnswer(invocation -> {
            Connection connection = invocation.getArgument(0);
            connection.assertKindMatchesConfigSubtype();
            ReflectionTestUtils.setField(connection, "id", 7L);
            return connection;
        });
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> inv.getArgument(0));
        var key = IntegrationKind.fromName(QuillroomConnection.KIND.name());
        var completed = new ConnectFinalization.Completed(
                "team", null, null, new QuillroomConnection.Settings(QuillroomConnection.SERVER, "team"));

        var stored = service.completeFirstConnection(attempt(key), completed);

        assertThat(stored.getKind()).isSameAs(QuillroomConnection.KIND);
    }

    private static ConnectFinalization.Completed slackCompletion() {
        return new ConnectFinalization.Completed(
                "T1", new BearerToken("new-token", null), "Acme", new SlackConfig("T1", "Acme", null));
    }

    @Test
    void shouldNotMoveAnAuthorizationOntoAnotherHistoricalConnection() {
        Connection boundAttempt = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        Connection another = newConnection(8L, 42L, IntegrationKind.SLACK, "T1", ConnectionState.DISCONNECTED);
        var completed = new ConnectFinalization.Completed("T1", new BearerToken("new-token", null), "Acme");
        when(connectionRepository.findByProviderAccount(42L, IntegrationKind.SLACK, "T1"))
                .thenReturn(Optional.of(another));
        assertThatThrownBy(() -> service.completeConnection(boundAttempt, completed, 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not belong to that connection");
        assertThat(another.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        verify(connectionRepository, never()).saveAndFlush(another);
        verify(connectionLifecycle, never())
                .connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong());
    }

    @Test
    void complete_transitionGuardRejects_throwsThrough() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        ConnectFinalization.Completed completed =
                new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenThrow(new IllegalStateException("Connection 7 cannot change from DISCONNECTED to ACTIVE."));

        assertThatThrownBy(() -> service.completeConnection(unconnected, completed, 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot change from");
    }

    @Test
    void complete_nullCredentials_noBlobStamped() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, ConnectionState.DISCONNECTED);
        ConnectFinalization.Completed completed = new ConnectFinalization.Completed("T1", null, null);
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> inv.getArgument(0));

        Connection result = service.completeConnection(unconnected, completed, 42L);

        assertThat(result.getCredentialsAlg()).isNull();
        assertThat(result.getCredentialsEncrypted()).isNull();
        verify(connectionLifecycle).connect(unconnected, completed, 42L);
    }

    @Test
    void shouldConnectAVerifiedInstanceWithItsConfigAndNoStoredCredential() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.FIGMA, null, ConnectionState.DISCONNECTED);
        when(connectionRepository.findAllByKindAndProviderAccountIdAndStateIn(
                        IntegrationKind.FIGMA, "4242", HOLDING_STATES))
                .thenReturn(List.of());
        when(connectionRepository.findByProviderAccount(42L, IntegrationKind.FIGMA, "4242"))
                .thenReturn(Optional.empty());
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> inv.getArgument(0));

        Connection result = service.completeConnection(unconnected, verifiedInstance(), 5L);

        assertThat(result.getProviderAccountId()).isEqualTo("4242");
        assertThat(result.getDisplayName()).isEqualTo("acme");
        assertThat(result.getConfig()).isEqualTo(new TestTool.Settings("4242"));
        assertThat(result.getCredentialsEncrypted()).isNull();
    }

    @Test
    void shouldRefuseAnInstanceThatAnotherWorkspaceHoldsWithoutNamingIt() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.FIGMA, null, ConnectionState.DISCONNECTED);
        when(connectionRepository.findAllByKindAndProviderAccountIdAndStateIn(
                        IntegrationKind.FIGMA, "4242", HOLDING_STATES))
                .thenReturn(List.of(heldBy(43L, ConnectionState.ACTIVE)));

        assertThatThrownBy(() -> service.completeConnection(unconnected, verifiedInstance(), 5L))
                .isInstanceOf(ConnectionCompletion.InstanceConnectedElsewhereException.class)
                .hasMessage("This Figma team is already connected to another workspace in Hephaestus."
                        + " Disconnect Figma there first, or ask an instance admin.");
        verify(connectionRepository, never()).saveAndFlush(any());
        verify(connectionLifecycle, never()).connect(any(), any(ConnectFinalization.Completed.class), anyLong());
    }

    @Test
    void shouldRefuseAnInstanceThatAConcurrentConnectBoundFirst() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.FIGMA, null, ConnectionState.DISCONNECTED);
        when(connectionRepository.findAllByKindAndProviderAccountIdAndStateIn(
                        IntegrationKind.FIGMA, "4242", HOLDING_STATES))
                .thenReturn(List.of())
                .thenReturn(List.of(heldBy(43L, ConnectionState.ACTIVE)));
        when(connectionRepository.findByProviderAccount(42L, IntegrationKind.FIGMA, "4242"))
                .thenReturn(Optional.empty());
        DataIntegrityViolationException violation = duplicateIn("connection");
        when(connectionRepository.saveAndFlush(any(Connection.class))).thenThrow(violation);

        assertThatThrownBy(() -> service.completeConnection(unconnected, verifiedInstance(), 5L))
                .isInstanceOf(ConnectionCompletion.InstanceConnectedElsewhereException.class)
                .hasCause(violation)
                .hasMessageContaining("another workspace in Hephaestus");
    }

    @Test
    void shouldRethrowAViolationOfAnotherTable() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.FIGMA, null, ConnectionState.DISCONNECTED);
        when(connectionRepository.findAllByKindAndProviderAccountIdAndStateIn(
                        IntegrationKind.FIGMA, "4242", HOLDING_STATES))
                .thenReturn(List.of());
        when(connectionRepository.findByProviderAccount(42L, IntegrationKind.FIGMA, "4242"))
                .thenReturn(Optional.empty());
        DataIntegrityViolationException violation = duplicateIn("connection_audit");
        when(connectionRepository.saveAndFlush(any(Connection.class))).thenThrow(violation);

        assertThatThrownBy(() -> service.completeConnection(unconnected, verifiedInstance(), 5L))
                .isSameAs(violation);
    }

    @Test
    void shouldSayThatTheWorkspaceWasConnectedInTheMeantimeWhenNoOtherWorkspaceHoldsTheInstance() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.FIGMA, null, ConnectionState.DISCONNECTED);
        DataIntegrityViolationException violation = duplicateIn("connection");
        when(connectionRepository.saveAndFlush(any(Connection.class))).thenThrow(violation);

        assertThatThrownBy(() -> service.completeConnection(unconnected, verifiedInstance(), 5L))
                .isInstanceOf(IllegalStateException.class)
                .hasCause(violation)
                .hasMessage("The workspace was connected in the meantime.");
    }

    @Test
    void shouldStoreWhatTheAdapterKeepsWhenAnActiveConnectionIsAuthorizedAgain() {
        var current = new SlackConfig("T1", "Acme", 30);
        var merged = new SlackConfig("T1", "Renamed", 30);
        Connection active = newConnection(8L, 42L, IntegrationKind.SLACK, "T1", ConnectionState.ACTIVE);
        active.setConfig(current);
        var completed = slackCompletion();
        when(slack.reauthorized(current, Objects.requireNonNull(completed.config())))
                .thenReturn(merged);
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(credentialBundleConverter.encrypt(any(), any())).thenReturn(new byte[] {0x02, 4, 5, 6});

        service.completeConnection(active, completed, 42L);

        assertThat(active.getConfig()).isEqualTo(merged);
    }

    @Test
    void shouldRefuseACallbackThatNamesAnotherInstanceThanTheActiveOne() {
        Connection active = newConnection(8L, 42L, IntegrationKind.FIGMA, "4242", ConnectionState.ACTIVE);
        var callback = Map.of("team", "4343");
        when(figma.claimedInstance(callback)).thenReturn(Optional.of("4343"));

        assertThatThrownBy(() -> service.validateKnownCallbackTarget(attempt(IntegrationKind.FIGMA), active, callback))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Disconnect the current connection");
    }

    @Test
    void shouldRefuseASignInThatReturnsAnotherAccountThanTheActiveOne() {
        Connection active = newConnection(8L, 42L, IntegrationKind.SLACK, "T0", ConnectionState.ACTIVE);

        assertThatThrownBy(() -> service.completeConnection(active, slackCompletion(), 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Disconnect the current connection");

        assertThat(active.getProviderAccountId()).isEqualTo("T0");
        verify(connectionRepository, never()).save(any(Connection.class));
        verify(connectionLifecycle, never())
                .connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong());
    }

    @Test
    void shouldRefuseAFirstConnectionBeforeItsCodeIsUsedWhenTheDataOfAnotherInstanceIsKept() {
        var callback = Map.of("team", "4343");
        when(figma.claimedInstance(callback)).thenReturn(Optional.of("4343"));
        doThrow(ConnectionDataKeptException.class)
                .when(connectionLifecycle)
                .requireNothingToErase(42L, IntegrationKind.FIGMA, "4343");

        assertThatThrownBy(() -> service.validateKnownCallbackTarget(attempt(IntegrationKind.FIGMA), null, callback))
                .isInstanceOf(ConnectionDataKeptException.class);
    }

    @Test
    void shouldAllowTheNewInstallationButRejectAStaleAttemptEvenWithAnActivePeer() {
        var peer = newConnection(7L, 42L, IntegrationKind.GITHUB, "71", ConnectionState.ACTIVE);
        var selected = newConnection(8L, 42L, IntegrationKind.GITHUB, "81", ConnectionState.ACTIVE);
        when(connectionRepository.findByWorkspaceIdAndKind(42L, IntegrationKind.GITHUB))
                .thenReturn(List.of(peer))
                .thenReturn(List.of(peer, selected));
        var attempts = new ConnectAttempts(connectionRepository);
        var attempt = attempts.start(42L, IntegrationKind.GITHUB, Instant.now(), 42L);

        assertThat(attempt.connectionId()).isNull();
        assertThat(service.findAttemptConnection(attempt)).isNull();

        ConnectionFixtures.reachState(selected, ConnectionState.DISCONNECTED);
        assertThatThrownBy(() -> service.findAttemptConnection(attempt)).isInstanceOf(IllegalStateException.class);
        ConnectionFixtures.reachState(selected, ConnectionState.ACTIVE);
        assertThatThrownBy(() -> service.findAttemptConnection(attempt)).isInstanceOf(IllegalStateException.class);
        var fresh = attempts.start(42L, IntegrationKind.GITHUB, Instant.now(), 42L);
        assertThat(service.findAttemptConnection(fresh)).isNull();
    }

    private static ConnectAttempt attempt(IntegrationKind kind) {
        return new ConnectAttempt(42L, kind, Instant.now(), 42L);
    }

    @Test
    void shouldAcceptACallbackThatNamesNoInstance() {
        Connection active = newConnection(8L, 42L, IntegrationKind.FIGMA, "4242", ConnectionState.ACTIVE);
        when(figma.claimedInstance(Map.of())).thenReturn(Optional.empty());

        assertThatCode(() -> service.validateKnownCallbackTarget(attempt(IntegrationKind.FIGMA), active, Map.of()))
                .doesNotThrowAnyException();
    }

    /** The answer of PostgreSQL to a second row in a unique index of {@code table}. */
    private static DataIntegrityViolationException duplicateIn(String table) {
        var refused = new PSQLException(
                new ServerErrorMessage("SERROR\0C23505\0Mduplicate key\0t" + table + "\0nuq_any\0\0"));
        return new DataIntegrityViolationException(
                "duplicate key", new ConstraintViolationException("duplicate key", refused, "uq_any"));
    }

    private void givenActiveSlackTeam(Connection... active) {
        when(connectionRepository.findAllByKindAndProviderAccountIdAndStateIn(
                        IntegrationKind.SLACK, "T1", Set.of(ConnectionState.ACTIVE)))
                .thenReturn(List.of(active));
    }

    private static final Set<ConnectionState> HOLDING_STATES = Set.of(ConnectionState.ACTIVE);

    private static ConnectFinalization.Completed verifiedInstance() {
        return new ConnectFinalization.Completed("4242", null, "acme", new TestTool.Settings("4242"));
    }

    private static Connection heldBy(long workspaceId, ConnectionState state) {
        return newConnection(90L, workspaceId, IntegrationKind.FIGMA, "4242", state);
    }

    private static Connection newConnection(
            long id,
            long workspaceId,
            IntegrationKind kind,
            @Nullable String providerAccountId,
            ConnectionState state) {
        ConnectionConfig cfg = switch (kind.name()) {
            case "GITHUB" ->
                new GitHubAppConfig(providerAccountId == null ? null : Long.valueOf(providerAccountId), null);
            case "GITLAB" -> new GitLabConfig("https://gitlab.com", 42L, null);
            case "SLACK" -> new SlackConfig(providerAccountId, null, null);
            case "FIGMA" -> new TestTool.Settings(providerAccountId);
            case "OUTLINE" -> new OutlineConfig("https://app.getoutline.com", providerAccountId);
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
        Connection c = new Connection(workspaceId, kind, cfg);
        ConnectionFixtures.reachState(c, state);
        ReflectionTestUtils.setField(c, "id", id);
        return c;
    }
}
