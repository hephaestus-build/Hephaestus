package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Covers the logic that moved out of the controller — workspace-scoped lookup +
 * inline-connection creation. The companion {@link ConnectionControllerTest} mocks
 * this service away to test the HTTP adapter shell in isolation.
 */
class ConnectionAdminServiceTest extends BaseUnitTest {

    @Mock
    private ConnectionRepository connectionRepository;

    @Mock
    private ConnectionLifecycle connectionLifecycle;

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @Mock
    private MemberLocks memberLocks;

    @Mock
    private EntityManager entityManager;

    @Mock
    private IntegrationCatalog tools;

    @Mock
    private ProviderResourceAdoption adoption;

    @Mock
    private ProviderResourceRegistrations registrations;

    @Mock
    private SourceProviderNamespaces namespaces;

    @Mock
    private ConnectedRepositories repositories;

    @Mock
    private ConnectionDataSweeper dataSweeper;

    @Mock
    private EndingTokens endingTokens;

    private CredentialBundleConverter credentialConverter;
    private ConnectionAdminService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        // Real converter so the encrypt/round-trip behaviour is exercised end-to-end.
        credentialConverter = new CredentialBundleConverter("a".repeat(32));
        service = new ConnectionAdminService(
                connectionRepository,
                connectionLifecycle,
                workspaces,
                memberLocks,
                tools,
                ConnectionFixtures.storeCredential(connectionRepository, credentialConverter),
                adoption,
                registrations,
                namespaces,
                repositories,
                dataSweeper,
                endingTokens);
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
        lenient().when(memberLocks.holdAdmin(17L, 42L)).thenReturn(true);
        lenient()
                .when(tools.connectableKinds())
                .thenReturn(TestTool.connectable().collect(Collectors.toSet()));
    }

    /** The lifecycle asks for admission under the lock of the workspace, which each role change takes first. */
    @Test
    void shouldEraseNothingWhenTheAdminLostTheRoleBeforeTheLock() {
        var connection =
                new Connection(42L, IntegrationKind.OUTLINE, new OutlineConfig("https://wiki.example.com", "team-1"));
        ReflectionTestUtils.setField(connection, "id", 7L);
        when(connectionLifecycle.disconnect(any(), any(), any(), any())).thenAnswer(call -> {
            call.<Consumer<Connection>>getArgument(3).accept(connection);
            return true;
        });
        when(memberLocks.holdAdmin(42L, 9L)).thenReturn(false);

        assertThatThrownBy(() -> service.disconnect(
                        connection, 9L, ConnectionLifecycle.Cause.credentialReplaced(7L, 9L), null, null))
                .isInstanceOf(AccessForbiddenException.class);
        verify(memberLocks).holdAdmin(42L, 9L);
        verifyNoInteractions(dataSweeper);
    }

    @Test
    void shouldNotAddASourceAfterTheAdminLostAccessDuringTokenVerification() {
        var confirmed = mock(WorkspaceTokens.Confirmed.class);
        when(workspaces.findStateForUpdate(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        when(memberLocks.holdAdmin(17L, 42L)).thenReturn(false);
        assertThatThrownBy(() -> service.addSource(17L, IntegrationKind.GITLAB, confirmed, 42L))
                .isInstanceOf(AccessForbiddenException.class);
        var order = inOrder(namespaces, workspaces, memberLocks);
        order.verify(namespaces).holdBeforeConnection();
        order.verify(workspaces).findStateForUpdate(17L);
        order.verify(memberLocks).holdAdmin(17L, 42L);
        verifyNoInteractions(confirmed, repositories);
    }

    @Test
    void shouldReadAConnectionOnlyTogetherWithItsWorkspace() {
        Connection connection = new Connection(7L, IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));
        when(connectionRepository.findByIdAndWorkspaceId(42L, 7L)).thenReturn(Optional.of(connection));

        assertThat(service.findInWorkspaceOrThrow(7L, 42L)).isSameAs(connection);
        assertThatThrownBy(() -> service.findInWorkspaceOrThrow(999L, 42L)).isInstanceOf(EntityNotFoundException.class);

        verify(connectionRepository, never()).findById(any());
    }

    @Test
    void createInlineConnection_happyPath() {
        long workspaceId = 17L;
        when(workspaces.findStateForUpdate(workspaceId))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(workspaceId, "test", "ACTIVE", true)));
        when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> {
            Connection saved = inv.getArgument(0);
            setId(saved, 99L);
            return saved;
        });
        when(connectionRepository.saveAndFlush(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        when(connectionLifecycle.connect(any(Connection.class), any(CheckedConnect.class), any()))
                .thenAnswer(inv -> {
                    Connection conn = inv.getArgument(0);
                    ConnectionFixtures.reachState(conn, ConnectionState.ACTIVE);
                    return conn;
                });

        var checked = new CheckedConnect.Install(
                new BearerToken("ol-test", null), new OutlineConfig("https://wiki.example.com", "200"));
        var inline = service.createInlineConnection(workspaceId, IntegrationKind.OUTLINE, checked, 42L);

        assertThat(inline.created()).isTrue();
        Connection result = inline.connection();
        assertThat(result.getId()).isEqualTo(99L);
        assertThat(result.getKind()).isEqualTo(IntegrationKind.OUTLINE);
        assertThat(result.getProviderAccountId()).isEqualTo("200");
        assertThat(result.getConfig())
                .isInstanceOfSatisfying(
                        OutlineConfig.class, cfg -> assertThat(cfg.serverUrl()).isEqualTo("https://wiki.example.com"));
        assertThat(result.getCredentialsAlg()).isEqualTo(CredentialBundleConverter.ALGORITHM_TAG);
        assertThat(result.getCredentialsEncrypted()).isNotNull();
        // Round-trip the freshly-encrypted blob to prove it's not a placeholder.
        assertThat(CredentialReaders.forTests(credentialConverter).credentialsOf(result))
                .contains(new BearerToken("ol-test", null));
        verify(connectionLifecycle).connect(result, checked, 42L);
    }

    @Test
    void createInlineConnection_missingWorkspace_throws() {
        when(workspaces.findStateForUpdate(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.createInlineConnection(
                        99L,
                        IntegrationKind.OUTLINE,
                        new CheckedConnect.Install(
                                new BearerToken("t", null), new OutlineConfig("https://wiki.example.com", "x")),
                        42L))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldRefuseToConnectAToolThatNoWorkspaceCanConnect() {
        when(workspaces.findStateForUpdate(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        var install = new CheckedConnect.Install(new BearerToken("token", null), new TestTool.Settings(null));

        assertThatThrownBy(() -> service.createInlineConnection(17L, TestTool.KIND, install, 42L))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(connectionRepository, adoption, registrations, connectionLifecycle);
    }

    @Test
    void shouldRejectAnInstallThatWouldSkipTheSourceReconnectLock() {
        when(workspaces.findStateForUpdate(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        String origin = "https://gitlab.example.test";
        var install = new CheckedConnect.Install(new BearerToken("fresh", null), new GitLabConfig(origin, 42L, null));

        assertThatThrownBy(() -> service.createInlineConnection(17L, IntegrationKind.GITLAB, install, 42L))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(connectionRepository, adoption, registrations, connectionLifecycle);
    }

    @Test
    void shouldLeaveTheCredentialUntouchedWhenTheConnectionChangesBeforeTheLock() {
        String origin = "https://gitlab.example.test";
        var config = new GitLabConfig(origin, 42L, null);
        var workspace = new Workspace();
        workspace.setId(17L);
        var previous = new Connection(workspace.getId(), IntegrationKind.GITLAB, config);
        setId(previous, 99L);
        ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
        long generation = previous.getCredentialsGeneration();
        when(workspaces.findStateForUpdate(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        when(connectionRepository.findByIdAndWorkspaceId(99L, 17L)).thenReturn(Optional.of(previous));
        doAnswer(call -> {
                    ReflectionTestUtils.setField(previous, "version", 1L);
                    return null;
                })
                .when(entityManager)
                .refresh(previous);
        var token = new BearerToken("fresh", null);
        var reconnect = new CheckedConnect.ReconnectSource(
                token, 99L, new TokenCheck.Account("group", AccountType.ORG), config);

        assertThatThrownBy(() -> service.createInlineConnection(17L, IntegrationKind.GITLAB, reconnect, 42L))
                .isInstanceOf(TransientDataAccessResourceException.class);

        var order = inOrder(namespaces, workspaces, memberLocks, adoption, connectionRepository, entityManager);
        // The copy fence comes before the workspace row (ProviderSyncLocks).
        order.verify(namespaces).holdBeforeConnection();
        order.verify(workspaces).findStateForUpdate(17L);
        // The role is asked under the workspace row, which each role change locks first.
        order.verify(memberLocks).holdAdmin(17L, 42L);
        order.verify(adoption).requireAdoptableChange(previous, config, token);
        order.verify(connectionRepository).acquireLifecycleLock(99L, 17L);
        order.verify(entityManager).refresh(previous);
        assertThat(previous.getCredentialsGeneration()).isEqualTo(generation);
        verifyNoInteractions(registrations, connectionLifecycle);
    }

    private static void setId(Connection c, long id) {
        ReflectionTestUtils.setField(c, "id", id);
    }
}
