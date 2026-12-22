package de.tum.cit.aet.hephaestus.connections.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.OAuthExchangeRepair;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.sql.SQLException;
import java.util.List;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

@Tag("unit")
class OAuthCallbackServiceTest extends BaseUnitTest {

    @Mock
    private ConnectionRepository connectionRepository;

    @Mock
    private ConnectionLifecycle connectionLifecycle;

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @Mock
    private WorkspaceRoots workspaceRoots;

    @Mock
    private CredentialBundleConverter credentialBundleConverter;

    @Mock
    private AccountMembershipQuery membershipQuery;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private ProviderResourceRegistrations registrations;

    @Mock
    private SourceProviderNamespaces namespaces;

    @Mock
    private ConnectionStrategy slack;

    private OAuthCallbackService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        lenient()
                .when(registrations.prepareCredentialCompletion(any(), any(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));

        lenient().when(membershipQuery.holdWorkspaceAdmin(anyLong(), anyLong())).thenReturn(true);

        lenient().when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(connectionRepository.saveAndFlush(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(slack.kind()).thenReturn(IntegrationKind.SLACK);
        when(slack.complete(anyLong(), any(), any())).thenCallRealMethod();
        service = new OAuthCallbackService(
                connectionRepository,
                connectionLifecycle,
                workspaces,
                workspaceRoots,
                ConnectionFixtures.storeCredential(connectionRepository, credentialBundleConverter),
                membershipQuery,
                transactionManager,
                registrations,
                mock(OAuthExchangeRepair.class),
                namespaces,
                List.of(slack));
    }

    @Test
    @DisplayName(
            "completeConnection stamps instance_key on a new row + transitions ACTIVE" + " with the captured actorRef")
    void complete_stampsInstanceKeyAndTransitions() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.UNINSTALLED);
        ConnectFinalization.Completed completed =
                new ConnectFinalization.Completed("T123", new BearerToken("xoxb", null), "Acme");
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> {
                    Connection c = inv.getArgument(0);
                    ConnectionFixtures.reachState(c, IntegrationState.ACTIVE);
                    return c;
                });
        when(credentialBundleConverter.encrypt(any(), any())).thenReturn(new byte[] {0x02, 1, 2, 3});

        Connection result = service.completeConnection(unconnected, completed, 42L);

        assertThat(result.getInstanceKey()).isEqualTo("T123");
        assertThat(result.getDisplayName()).isEqualTo("Acme");
        assertThat(result.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(result.getCredentialsAlg()).isEqualTo("aesgcm-v2");

        // The copy fence comes before the connection row that the completion locks (ProviderSyncLocks).
        var order = inOrder(namespaces, slack, workspaceRoots, membershipQuery, registrations, connectionLifecycle);
        order.verify(namespaces).holdBeforeConnection();
        order.verify(slack).complete(eq(42L), eq(completed), any());
        // The role is asked under the workspace row, which each role change locks first.
        order.verify(workspaceRoots).beginConnection(42L);
        order.verify(membershipQuery).holdWorkspaceAdmin(42L, 42L);
        order.verify(registrations).prepareCredentialCompletion(any(), any(), any(), any());
        order.verify(connectionLifecycle).connect(unconnected, completed, 42L);
    }

    @Test
    void shouldChangeNoConnectionWhenTheAccountMayNoLongerConnect() {
        Connection active = newConnection(8L, 42L, IntegrationKind.SLACK, "T1", IntegrationState.ACTIVE);
        when(membershipQuery.holdWorkspaceAdmin(42L, 5L)).thenReturn(false);

        assertThatThrownBy(() -> service.completeConnection(active, slackCompletion(), 5L))
                .isInstanceOf(OAuthCallbackService.NotAllowedException.class);

        verify(registrations, never()).prepareCredentialCompletion(any(), any(), any(), any());
        verify(connectionRepository, never()).saveAndFlush(any());
        verify(connectionLifecycle, never()).connect(any(), any(ConnectFinalization.Completed.class), anyLong());
    }

    @Test
    void complete_conflictingInstanceKey_throws() {
        Connection existing = newConnection(7L, 42L, IntegrationKind.SLACK, "T_ORIG", IntegrationState.ACTIVE);
        ConnectFinalization.Completed completed =
                new ConnectFinalization.Completed("T_NEW", new BearerToken("t", null), "Renamed");
        assertThatThrownBy(() -> service.completeConnection(existing, completed, 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Disconnect the current connection");
    }

    @Test
    void complete_slackTeamAlreadyActiveInSameWorkspace_refreshesActiveConnection() {
        Connection active = newConnection(8L, 42L, IntegrationKind.SLACK, "T1", IntegrationState.ACTIVE);
        ConnectFinalization.Completed completed =
                new ConnectFinalization.Completed("T1", new BearerToken("new-token", null), "Acme");
        givenActiveSlackTeam(active);
        when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(42L, IntegrationKind.SLACK, "T1"))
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
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.UNINSTALLED);
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> inv.getArgument(0));
        when(credentialBundleConverter.encrypt(any(), any())).thenReturn(new byte[] {0x02, 4, 5, 6});

        service.completeConnection(unconnected, slackCompletion(), 42L);

        assertThat(unconnected.getConfig()).isEqualTo(new ConnectionConfig.SlackConfig("T1", "Acme", null, Set.of()));
    }

    private static ConnectFinalization.Completed slackCompletion() {
        return new ConnectFinalization.Completed(
                "T1",
                new BearerToken("new-token", null),
                "Acme",
                new ConnectionConfig.SlackConfig("T1", "Acme", null, Set.of()));
    }

    @Test
    void shouldNotMoveAnAuthorizationOntoAnotherHistoricalConnection() {
        Connection boundAttempt = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.UNINSTALLED);
        Connection another = newConnection(8L, 42L, IntegrationKind.SLACK, "T1", IntegrationState.UNINSTALLED);
        var completed = new ConnectFinalization.Completed("T1", new BearerToken("new-token", null), "Acme");
        when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(42L, IntegrationKind.SLACK, "T1"))
                .thenReturn(Optional.of(another));
        assertThatThrownBy(() -> service.completeConnection(boundAttempt, completed, 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not belong to that connection");
        assertThat(another.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(connectionRepository, never()).saveAndFlush(another);
        verify(connectionLifecycle, never())
                .connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong());
    }

    @Test
    void complete_transitionGuardRejects_throwsThrough() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.UNINSTALLED);
        ConnectFinalization.Completed completed =
                new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenThrow(new IllegalStateException("Connection 7 cannot change from UNINSTALLED to ACTIVE."));

        assertThatThrownBy(() -> service.completeConnection(unconnected, completed, 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot change from");
    }

    @Test
    void complete_nullCredentials_noBlobStamped() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.UNINSTALLED);
        ConnectFinalization.Completed completed = new ConnectFinalization.Completed("T1", null, null);
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> inv.getArgument(0));

        Connection result = service.completeConnection(unconnected, completed, 42L);

        assertThat(result.getCredentialsAlg()).isNull();
        assertThat(result.getCredentialsEncrypted()).isNull();
        verify(connectionLifecycle).connect(unconnected, completed, 42L);
    }

    @Test
    void shouldConnectAVerifiedGitHubInstallationWithItsConfigAndNoStoredCredential() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.GITHUB, null, IntegrationState.UNINSTALLED);
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.GITHUB, "4242", HOLDING_AN_INSTALLATION))
                .thenReturn(List.of());
        when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(42L, IntegrationKind.GITHUB, "4242"))
                .thenReturn(Optional.empty());
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectFinalization.Completed.class), anyLong()))
                .thenAnswer(inv -> inv.getArgument(0));

        Connection result = service.completeConnection(unconnected, verifiedInstallation(4242L), 5L);

        assertThat(result.getInstanceKey()).isEqualTo("4242");
        assertThat(result.getDisplayName()).isEqualTo("acme");
        assertThat(result.getConfig()).isEqualTo(new ConnectionConfig.GitHubAppConfig(4242L, "acme", null, Set.of()));
        assertThat(result.getCredentialsEncrypted()).isNull();
    }

    @Test
    void shouldNameTheHoldingWorkspaceToItsAdministratorWhenAGitHubInstallationIsConnectedElsewhere() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.GITHUB, null, IntegrationState.UNINSTALLED);
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.GITHUB, "4242", HOLDING_AN_INSTALLATION))
                .thenReturn(List.of(heldBy(43L, IntegrationState.ACTIVE)));
        when(membershipQuery.isAdministrator(43L, 5L)).thenReturn(true);
        givenTheHoldingWorkspace();

        assertThatThrownBy(() -> service.completeConnection(unconnected, verifiedInstallation(4242L), 5L))
                .isInstanceOf(OAuthCallbackService.InstanceConnectedElsewhereException.class)
                .hasMessage("This GitHub App installation is already connected to the Hephaestus"
                        + " workspace \"Acme Engineering\" (acme-eng). Disconnect GitHub there"
                        + " before you connect it here.");
        verify(connectionRepository, never()).saveAndFlush(any());
        verifyNoInteractions(connectionLifecycle);
    }

    @Test
    void shouldNotNameTheHoldingWorkspaceToSomeoneWhoDoesNotAdministerIt() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.GITHUB, null, IntegrationState.UNINSTALLED);
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.GITHUB, "4242", HOLDING_AN_INSTALLATION))
                .thenReturn(List.of(heldBy(43L, IntegrationState.ACTIVE)));
        givenTheHoldingWorkspace();

        assertThatThrownBy(() -> service.completeConnection(unconnected, verifiedInstallation(4242L), 5L))
                .isInstanceOf(OAuthCallbackService.InstanceConnectedElsewhereException.class)
                .hasMessage("This GitHub App installation is already connected to another Hephaestus"
                        + " workspace. A workspace admin there must disconnect GitHub first.");
    }

    @Test
    void shouldRefuseAGitHubInstallationThatAConcurrentConnectBoundFirst() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.GITHUB, null, IntegrationState.UNINSTALLED);
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.GITHUB, "4242", HOLDING_AN_INSTALLATION))
                .thenReturn(List.of())
                .thenReturn(List.of(heldBy(43L, IntegrationState.ACTIVE)));
        givenTheHoldingWorkspace();
        when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(42L, IntegrationKind.GITHUB, "4242"))
                .thenReturn(Optional.empty());
        DataIntegrityViolationException violation = new DataIntegrityViolationException(
                "duplicate key",
                new ConstraintViolationException(
                        "duplicate key", new SQLException("duplicate key"), "uq_connection_one_github_installation"));
        when(connectionRepository.saveAndFlush(any(Connection.class))).thenThrow(violation);

        assertThatThrownBy(() -> service.completeConnection(unconnected, verifiedInstallation(4242L), 5L))
                .isInstanceOf(OAuthCallbackService.InstanceConnectedElsewhereException.class)
                .hasCause(violation)
                .hasMessageContaining("another Hephaestus workspace");
    }

    @Test
    void shouldRethrowAViolationOfAnotherConstraintWhenConnectingGitHub() {
        Connection unconnected = newConnection(7L, 42L, IntegrationKind.GITHUB, null, IntegrationState.UNINSTALLED);
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.GITHUB, "4242", HOLDING_AN_INSTALLATION))
                .thenReturn(List.of());
        when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(42L, IntegrationKind.GITHUB, "4242"))
                .thenReturn(Optional.empty());
        DataIntegrityViolationException violation = new DataIntegrityViolationException(
                "duplicate key",
                new ConstraintViolationException(
                        "duplicate key", new SQLException("duplicate key"), "uq_connection_one_active_slack_per_team"));
        when(connectionRepository.saveAndFlush(any(Connection.class))).thenThrow(violation);

        assertThatThrownBy(() -> service.completeConnection(unconnected, verifiedInstallation(4242L), 5L))
                .isSameAs(violation);
    }

    private void givenTheHoldingWorkspace() {
        when(workspaces.findById(43L))
                .thenReturn(
                        Optional.of(new WorkspaceSummaryQuery.WorkspaceSummary(43L, "acme-eng", "Acme Engineering")));
    }

    private void givenActiveSlackTeam(Connection... active) {
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.SLACK, "T1", Set.of(IntegrationState.ACTIVE)))
                .thenReturn(List.of(active));
    }

    private static final Set<IntegrationState> HOLDING_AN_INSTALLATION = Set.of(IntegrationState.ACTIVE);

    private static ConnectFinalization.Completed verifiedInstallation(long installationId) {
        return new ConnectFinalization.Completed(
                Long.toString(installationId),
                null,
                "acme",
                new ConnectionConfig.GitHubAppConfig(installationId, "acme", null, Set.of()));
    }

    private static Connection heldBy(long workspaceId, IntegrationState state) {
        return newConnection(90L, workspaceId, IntegrationKind.GITHUB, "4242", state);
    }

    private static Connection newConnection(
            long id, long workspaceId, IntegrationKind kind, @Nullable String instanceKey, IntegrationState state) {
        ConnectionConfig cfg = switch (kind) {
            case GITHUB -> new ConnectionConfig.GitHubAppConfig(null, null, null, Set.of());
            case GITLAB -> new ConnectionConfig.GitLabConfig("https://gitlab.com", 42L, null, Set.of(), null);
            case SLACK -> new ConnectionConfig.SlackConfig(null, null, null, Set.of());
            case FIGMA -> new ConnectionConfig.FigmaConfig();
            case OUTLINE -> new ConnectionConfig.OutlineConfig("https://app.getoutline.com", null, null, Set.of());
        };
        Connection c = new Connection(workspaceId, kind, instanceKey, cfg);
        ConnectionFixtures.reachState(c, state);
        ReflectionTestUtils.setField(c, "id", id);
        return c;
    }
}
