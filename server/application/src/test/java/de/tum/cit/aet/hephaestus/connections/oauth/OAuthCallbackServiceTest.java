package de.tum.cit.aet.hephaestus.connections.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.OAuthExchangeRepair;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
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
import org.mockito.ArgumentCaptor;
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

        when(slack.kind()).thenReturn(IntegrationKind.SLACK);
        service = new OAuthCallbackService(
                connectionRepository,
                connectionLifecycle,
                workspaces,
                workspaceRoots,
                credentialBundleConverter,
                membershipQuery,
                transactionManager,
                registrations,
                mock(OAuthExchangeRepair.class),
                namespaces,
                List.of(slack));
    }

    @Test
    @DisplayName("completeConnection stamps instance_key on a fresh PENDING row + transitions ACTIVE"
            + " with the captured actorRef")
    void complete_stampsInstanceKeyAndTransitions() {
        Connection pending = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.PENDING);
        ConnectFinalization.Completed completed =
                new ConnectFinalization.Completed("T123", new BearerToken("xoxb", null), "Acme");
        when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(connectionLifecycle.transition(any(Connection.class), any(TransitionRequest.class)))
                .thenAnswer(inv -> {
                    Connection c = inv.getArgument(0);
                    ConnectionFixtures.reachState(c, IntegrationState.ACTIVE);
                    return c;
                });
        when(credentialBundleConverter.encrypt(any(), any())).thenReturn(new byte[] {0x02, 1, 2, 3});

        Connection result = service.completeConnection(pending, completed, 42L);

        assertThat(result.getInstanceKey()).isEqualTo("T123");
        assertThat(result.getDisplayName()).isEqualTo("Acme");
        assertThat(result.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(result.getCredentialsAlg()).isEqualTo("aesgcm-v2");

        ArgumentCaptor<TransitionRequest> req = ArgumentCaptor.forClass(TransitionRequest.class);
        // The copy fence comes before the connection row that the completion locks (ProviderSyncLocks).
        var order = inOrder(namespaces, slack, registrations, connectionLifecycle);
        order.verify(namespaces).holdBeforeConnection();
        var target = new IntegrationRef(IntegrationKind.SLACK, 42L, "T123");
        order.verify(slack).holdForCompletion(target);
        order.verify(registrations).prepareCredentialCompletion(any(), any(), any(), any());
        order.verify(connectionLifecycle).transition(any(Connection.class), req.capture());
        order.verify(slack).afterCompletion(target);
        assertThat(req.getValue().next()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(req.getValue().eventType()).isEqualTo("OAUTH_COMPLETE");
        assertThat(req.getValue().actorKind()).isEqualTo("USER");
        assertThat(req.getValue().actorAccountId()).isEqualTo(42L);
        assertThat(req.getValue().correlationId()).startsWith("oauth-T123-");
        assertThat(req.getValue().detail()).isEqualTo("Acme");
    }

    @Test
    void shouldKeepAccountActorAbsentWhenOAuthStateHasNone() {
        Connection pending = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.PENDING);
        ConnectFinalization.Completed completed =
                new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);
        when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(connectionLifecycle.transition(any(Connection.class), any(TransitionRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        service.completeConnection(pending, completed, null);

        ArgumentCaptor<TransitionRequest> req = ArgumentCaptor.forClass(TransitionRequest.class);
        verify(connectionLifecycle).transition(any(Connection.class), req.capture());
        assertThat(req.getValue().actorAccountId()).isNull();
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
        when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(connectionLifecycle.transition(any(Connection.class), any(TransitionRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(credentialBundleConverter.encrypt(any(), any())).thenReturn(new byte[] {0x02, 4, 5, 6});

        Connection result = service.completeConnection(active, completed, 42L);

        assertThat(result).isSameAs(active);
        assertThat(active.getDisplayName()).isEqualTo("Acme");
        assertThat(active.getCredentialsAlg()).isEqualTo("aesgcm-v2");
        verify(connectionRepository).save(active);
        verify(connectionRepository, never()).delete(any(Connection.class));
        verify(connectionLifecycle).transition(eq(active), any(TransitionRequest.class));
    }

    @Test
    void complete_firstSlackConnect_takesTheProviderDefaults() {
        Connection pending = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.PENDING);
        when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(connectionLifecycle.transition(any(Connection.class), any(TransitionRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(credentialBundleConverter.encrypt(any(), any())).thenReturn(new byte[] {0x02, 4, 5, 6});

        service.completeConnection(pending, slackCompletion(), 42L);

        assertThat(pending.getConfig()).isEqualTo(new ConnectionConfig.SlackConfig("T1", "Acme", null, Set.of()));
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
        Connection boundAttempt = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.PENDING);
        Connection another = newConnection(8L, 42L, IntegrationKind.SLACK, "T1", IntegrationState.UNINSTALLED);
        var completed = new ConnectFinalization.Completed("T1", new BearerToken("new-token", null), "Acme");
        when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(42L, IntegrationKind.SLACK, "T1"))
                .thenReturn(Optional.of(another));
        assertThatThrownBy(() -> service.completeConnection(boundAttempt, completed, 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not belong to that connection");
        assertThat(another.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        verify(connectionRepository, never()).save(another);
        verify(connectionLifecycle, never()).transition(any(Connection.class), any(TransitionRequest.class));
    }

    @Test
    void complete_transitionGuardRejects_throwsThrough() {
        Connection pending = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.PENDING);
        ConnectFinalization.Completed completed =
                new ConnectFinalization.Completed("T1", new BearerToken("t", null), null);
        when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(connectionLifecycle.transition(any(Connection.class), any(TransitionRequest.class)))
                .thenThrow(new IllegalStateException("Connection 7 cannot change from UNINSTALLED to ACTIVE."));

        assertThatThrownBy(() -> service.completeConnection(pending, completed, 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot change from");
    }

    @Test
    void complete_nullCredentials_noBlobStamped() {
        Connection pending = newConnection(7L, 42L, IntegrationKind.SLACK, null, IntegrationState.PENDING);
        ConnectFinalization.Completed completed = new ConnectFinalization.Completed("T1", null, null);
        when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(connectionLifecycle.transition(any(Connection.class), any(TransitionRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Connection result = service.completeConnection(pending, completed, 42L);

        assertThat(result.getCredentialsAlg()).isNull();
        assertThat(result.getCredentialsEncrypted()).isNull();
        verify(connectionLifecycle).transition(eq(pending), any(TransitionRequest.class));
    }

    @Test
    void shouldConnectAVerifiedGitHubInstallationWithItsConfigAndNoStoredCredential() {
        Connection pending = newConnection(7L, 42L, IntegrationKind.GITHUB, null, IntegrationState.PENDING);
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.GITHUB, "4242", HOLDING_AN_INSTALLATION))
                .thenReturn(List.of());
        when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(42L, IntegrationKind.GITHUB, "4242"))
                .thenReturn(Optional.empty());
        when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(connectionLifecycle.transition(any(Connection.class), any(TransitionRequest.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Connection result = service.completeConnection(pending, verifiedInstallation(4242L), 5L);

        assertThat(result.getInstanceKey()).isEqualTo("4242");
        assertThat(result.getDisplayName()).isEqualTo("acme");
        assertThat(result.getConfig()).isEqualTo(new ConnectionConfig.GitHubAppConfig(4242L, "acme", null, Set.of()));
        assertThat(result.getCredentialsEncrypted()).isNull();
    }

    @Test
    void shouldNameTheHoldingWorkspaceToItsAdministratorWhenAGitHubInstallationIsConnectedElsewhere() {
        Connection pending = newConnection(7L, 42L, IntegrationKind.GITHUB, null, IntegrationState.PENDING);
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.GITHUB, "4242", HOLDING_AN_INSTALLATION))
                .thenReturn(List.of(heldBy(43L, IntegrationState.ACTIVE)));
        when(membershipQuery.isAdministrator(43L, 5L)).thenReturn(true);

        assertThatThrownBy(() -> service.completeConnection(pending, verifiedInstallation(4242L), 5L))
                .isInstanceOf(OAuthCallbackService.InstanceConnectedElsewhereException.class)
                .hasMessage("This GitHub App installation is already connected to the Hephaestus"
                        + " workspace \"Acme Engineering\" (acme-eng). Disconnect GitHub there"
                        + " before you connect it here.");
        verify(connectionRepository, never()).save(any());
        verify(connectionLifecycle, never()).transition(any(), any());
    }

    @Test
    void shouldNotNameTheHoldingWorkspaceToSomeoneWhoDoesNotAdministerIt() {
        Connection pending = newConnection(7L, 42L, IntegrationKind.GITHUB, null, IntegrationState.PENDING);
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.GITHUB, "4242", HOLDING_AN_INSTALLATION))
                .thenReturn(List.of(heldBy(43L, IntegrationState.ACTIVE)));

        assertThatThrownBy(() -> service.completeConnection(pending, verifiedInstallation(4242L), 5L))
                .isInstanceOf(OAuthCallbackService.InstanceConnectedElsewhereException.class)
                .hasMessage("This GitHub App installation is already connected to another Hephaestus"
                        + " workspace. A workspace admin there must disconnect GitHub first.");
    }

    @Test
    void shouldRefuseAGitHubInstallationThatAConcurrentConnectBoundFirst() {
        Connection pending = newConnection(7L, 42L, IntegrationKind.GITHUB, null, IntegrationState.PENDING);
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.GITHUB, "4242", HOLDING_AN_INSTALLATION))
                .thenReturn(List.of())
                .thenReturn(List.of(heldBy(43L, IntegrationState.ACTIVE)));
        when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(42L, IntegrationKind.GITHUB, "4242"))
                .thenReturn(Optional.empty());
        DataIntegrityViolationException violation = new DataIntegrityViolationException(
                "duplicate key",
                new ConstraintViolationException(
                        "duplicate key", new SQLException("duplicate key"), "uq_connection_one_github_installation"));
        when(connectionRepository.save(any(Connection.class))).thenThrow(violation);

        assertThatThrownBy(() -> service.completeConnection(pending, verifiedInstallation(4242L), 5L))
                .isInstanceOf(OAuthCallbackService.InstanceConnectedElsewhereException.class)
                .hasCause(violation)
                .hasMessageContaining("another Hephaestus workspace");
    }

    @Test
    void shouldRethrowAViolationOfAnotherConstraintWhenConnectingGitHub() {
        Connection pending = newConnection(7L, 42L, IntegrationKind.GITHUB, null, IntegrationState.PENDING);
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.GITHUB, "4242", HOLDING_AN_INSTALLATION))
                .thenReturn(List.of());
        when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(42L, IntegrationKind.GITHUB, "4242"))
                .thenReturn(Optional.empty());
        DataIntegrityViolationException violation = new DataIntegrityViolationException(
                "duplicate key",
                new ConstraintViolationException(
                        "duplicate key", new SQLException("duplicate key"), "uq_connection_one_active_slack_per_team"));
        when(connectionRepository.save(any(Connection.class))).thenThrow(violation);

        assertThatThrownBy(() -> service.completeConnection(pending, verifiedInstallation(4242L), 5L))
                .isSameAs(violation);
    }

    private void givenActiveSlackTeam(Connection... active) {
        when(connectionRepository.findAllByKindAndInstanceKeyAndStateIn(
                        IntegrationKind.SLACK, "T1", Set.of(IntegrationState.ACTIVE)))
                .thenReturn(List.of(active));
    }

    private static final Set<IntegrationState> HOLDING_AN_INSTALLATION =
            Set.of(IntegrationState.PENDING, IntegrationState.ACTIVE);

    private static ConnectFinalization.Completed verifiedInstallation(long installationId) {
        return new ConnectFinalization.Completed(
                Long.toString(installationId),
                null,
                "acme",
                new ConnectionConfig.GitHubAppConfig(installationId, "acme", null, Set.of()));
    }

    private static Connection heldBy(long workspaceId, IntegrationState state) {
        Connection holder = newConnection(90L, workspaceId, IntegrationKind.GITHUB, "4242", state);
        holder.getWorkspace().setDisplayName("Acme Engineering");
        holder.getWorkspace().setWorkspaceSlug("acme-eng");
        return holder;
    }

    private static Connection newConnection(
            long id, long workspaceId, IntegrationKind kind, @Nullable String instanceKey, IntegrationState state) {
        Workspace ws = new Workspace();
        ws.setId(workspaceId);
        ConnectionConfig cfg = switch (kind) {
            case GITHUB -> new ConnectionConfig.GitHubAppConfig(null, null, null, Set.of());
            case GITLAB -> new ConnectionConfig.GitLabConfig("https://gitlab.com", 42L, null, Set.of(), null);
            case SLACK -> new ConnectionConfig.SlackConfig(null, null, null, Set.of());
            case FIGMA -> new ConnectionConfig.FigmaConfig();
            case OUTLINE -> new ConnectionConfig.OutlineConfig("https://app.getoutline.com", null, null, Set.of());
        };
        Connection c = new Connection(ws, kind, instanceKey, cfg);
        ConnectionFixtures.reachState(c, state);
        ReflectionTestUtils.setField(c, "id", id);
        return c;
    }
}
