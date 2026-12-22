package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService.TransitionRequest;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderNames;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.CredentialReaders;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.context.ApplicationEventPublisher;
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
    private ConnectionService connectionService;

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @Mock
    private EntityManager entityManager;

    @Mock
    private ProviderNames.Registered providerNames;

    @Mock
    private ProviderResourceRepairs repairs;

    @Mock
    private ProviderResourceRegistrations registrations;

    @Mock
    private SourceProviderNamespaces namespaces;

    private CredentialBundleConverter credentialConverter;
    private ConnectionAdminService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        // Real converter so the encrypt/round-trip behaviour is exercised end-to-end.
        credentialConverter = new CredentialBundleConverter("a".repeat(32));
        service = new ConnectionAdminService(
                connectionRepository,
                connectionService,
                workspaces,
                providerNames,
                credentialConverter,
                repairs,
                registrations,
                mock(ApplicationEventPublisher.class),
                namespaces);
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
    }

    @Test
    void catalogShowsTheLiveBindingWithItsOwnCredentialAndHidesTheOtherScm() {
        when(providerNames.registeredKinds())
                .thenReturn(Set.of(
                        IntegrationKind.GITHUB, IntegrationKind.GITLAB, IntegrationKind.FIGMA, IntegrationKind.SLACK));
        when(providerNames.displayName(IntegrationKind.GITHUB)).thenReturn("GitHub");
        when(providerNames.displayName(IntegrationKind.SLACK)).thenReturn("Slack");
        var live = new SummaryRow(
                12,
                IntegrationKind.GITHUB,
                IntegrationState.ACTIVE,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                false,
                true,
                null,
                Problem.CREDENTIAL_REVOKED,
                4L);
        var removed = new SummaryRow(
                13,
                IntegrationKind.GITHUB,
                IntegrationState.UNINSTALLED,
                null,
                Instant.EPOCH.plusSeconds(1),
                Instant.EPOCH.plusSeconds(1),
                true,
                false,
                null,
                null,
                2L);
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(removed, live));

        assertThat(service.catalog(1L, Set.of(IntegrationKind.GITHUB)))
                .containsExactly(
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.GITHUB,
                                "GitHub",
                                true,
                                true,
                                12L,
                                IntegrationState.ACTIVE,
                                false,
                                true,
                                null,
                                Problem.CREDENTIAL_REVOKED,
                                "\"4\""),
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.SLACK,
                                "Slack",
                                false,
                                false,
                                null,
                                null,
                                false,
                                false,
                                null,
                                null,
                                null));
    }

    @Test
    void disabledGitLabKeepsTheRemovedGroupVisibleWithoutOfferingReconnect() {
        when(providerNames.registeredKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
        when(providerNames.displayName(IntegrationKind.GITLAB)).thenReturn("GitLab");
        var removed = new SummaryRow(
                8,
                IntegrationKind.GITLAB,
                IntegrationState.UNINSTALLED,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                false,
                false,
                null,
                null,
                2L);
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(removed));

        assertThat(service.catalog(1L, Set.of()))
                .containsExactly(new IntegrationCatalogEntryDTO(
                        IntegrationKind.GITLAB,
                        "GitLab",
                        false,
                        false,
                        8L,
                        IntegrationState.UNINSTALLED,
                        false,
                        false,
                        null,
                        null,
                        "\"2\""));
    }

    @Test
    void catalogKeepsTheLastRemovedInstallationForRepairAndAllowsAnotherScm() {
        when(providerNames.registeredKinds()).thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB));
        when(providerNames.displayName(IntegrationKind.GITHUB)).thenReturn("GitHub");
        when(providerNames.displayName(IntegrationKind.GITLAB)).thenReturn("GitLab");
        var older = new SummaryRow(
                8,
                IntegrationKind.GITHUB,
                IntegrationState.UNINSTALLED,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                false,
                true,
                null,
                null,
                2L);
        // Older versions could store an installation identity in the credential column.
        var latest = new SummaryRow(
                9,
                IntegrationKind.GITHUB,
                IntegrationState.UNINSTALLED,
                null,
                Instant.EPOCH.plusSeconds(1),
                Instant.EPOCH.plusSeconds(1),
                true,
                true,
                Instant.EPOCH,
                null,
                6L);
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(older, latest));

        assertThat(service.catalog(1L, Set.of(IntegrationKind.GITLAB)))
                .containsExactly(
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.GITHUB,
                                "GitHub",
                                false,
                                false,
                                9L,
                                IntegrationState.UNINSTALLED,
                                true,
                                false,
                                null,
                                null,
                                "\"6\""),
                        new IntegrationCatalogEntryDTO(
                                IntegrationKind.GITLAB,
                                "GitLab",
                                false,
                                true,
                                null,
                                null,
                                false,
                                false,
                                null,
                                null,
                                null));
    }

    @Test
    void shouldReportAnUnreadableCredentialOnlyForAConnectionThatUsesOne() {
        Instant failed = Instant.EPOCH.plusSeconds(3);
        when(connectionRepository.findSummaryRows(7L))
                .thenReturn(List.of(
                        new SummaryRow(
                                11,
                                IntegrationKind.GITHUB,
                                IntegrationState.ACTIVE,
                                "acme",
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(1),
                                true,
                                true,
                                failed,
                                null,
                                4L),
                        new SummaryRow(
                                12,
                                IntegrationKind.OUTLINE,
                                IntegrationState.ACTIVE,
                                null,
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(2),
                                false,
                                true,
                                failed,
                                Problem.CREDENTIAL_REVOKED,
                                5L)));

        assertThat(service.listForWorkspace(7L))
                .containsExactly(
                        new ConnectionSummaryDTO(
                                11L,
                                IntegrationKind.GITHUB,
                                IntegrationFamily.SCM,
                                IntegrationState.ACTIVE,
                                "acme",
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(1),
                                null,
                                null,
                                "\"4\""),
                        new ConnectionSummaryDTO(
                                12L,
                                IntegrationKind.OUTLINE,
                                IntegrationKind.OUTLINE.family(),
                                IntegrationState.ACTIVE,
                                null,
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(2),
                                failed,
                                Problem.CREDENTIAL_REVOKED,
                                "\"5\""));
    }

    @Test
    void findInWorkspaceOrThrow_matchingWorkspace_returns() {
        long workspaceId = 7L;
        Workspace ws = new Workspace();
        ws.setId(workspaceId);
        Connection c = new Connection(
                ws, IntegrationKind.GITHUB, "100", new ConnectionConfig.GitHubAppConfig(100L, null, null, Set.of()));
        when(connectionRepository.findById(42L)).thenReturn(Optional.of(c));

        assertThat(service.findInWorkspaceOrThrow(workspaceId, 42L)).isSameAs(c);
    }

    @Test
    void findInWorkspaceOrThrow_missingId_throws() {
        when(connectionRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.findInWorkspaceOrThrow(7L, 99L)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void findInWorkspaceOrThrow_wrongWorkspace_throws() {
        Workspace ws = new Workspace();
        ws.setId(1L);
        Connection c = new Connection(
                ws, IntegrationKind.GITHUB, "100", new ConnectionConfig.GitHubAppConfig(100L, null, null, Set.of()));
        when(connectionRepository.findById(42L)).thenReturn(Optional.of(c));

        // requested workspace 999 != actual 1
        assertThatThrownBy(() -> service.findInWorkspaceOrThrow(999L, 42L)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void createInlineConnection_happyPath() {
        long workspaceId = 17L;
        Workspace workspace = new Workspace();
        workspace.setId(workspaceId);
        when(workspaces.findState(workspaceId))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(workspaceId, "test", "ACTIVE", true)));
        when(entityManager.getReference(Workspace.class, workspaceId)).thenReturn(workspace);
        when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> {
            Connection saved = inv.getArgument(0);
            setId(saved, 99L);
            return saved;
        });
        when(connectionService.transition(any(Connection.class), any(TransitionRequest.class)))
                .thenAnswer(inv -> {
                    Connection conn = inv.getArgument(0);
                    ConnectionFixtures.reachState(conn, IntegrationState.ACTIVE);
                    return conn;
                });

        var inline = service.createInlineConnection(
                workspaceId,
                IntegrationKind.OUTLINE,
                new ConnectInitiation.Install(
                        new BearerToken("ol-test", null),
                        "200",
                        new ConnectionConfig.OutlineConfig("https://wiki.example.com", null, null, Set.of())),
                42L);

        assertThat(inline.created()).isTrue();
        Connection result = inline.connection();
        assertThat(result.getId()).isEqualTo(99L);
        assertThat(result.getKind()).isEqualTo(IntegrationKind.OUTLINE);
        assertThat(result.getInstanceKey()).isEqualTo("200");
        assertThat(result.getConfig())
                .isInstanceOfSatisfying(
                        ConnectionConfig.OutlineConfig.class,
                        cfg -> assertThat(cfg.serverUrl()).isEqualTo("https://wiki.example.com"));
        assertThat(result.getCredentialsAlg()).isEqualTo(CredentialBundleConverter.ALGORITHM_TAG);
        assertThat(result.getCredentialsEncrypted()).isNotNull();
        // Round-trip the freshly-encrypted blob to prove it's not a placeholder.
        assertThat(CredentialReaders.forTests(credentialConverter).credentialsOf(result))
                .contains(new BearerToken("ol-test", null));

        ArgumentCaptor<TransitionRequest> req = ArgumentCaptor.forClass(TransitionRequest.class);
        verify(connectionService).transition(any(Connection.class), req.capture());
        assertThat(req.getValue().next()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(req.getValue().eventType()).isEqualTo("INITIATE");
        assertThat(req.getValue().actorAccountId()).isEqualTo(42L);
        assertThat(req.getValue().correlationId()).startsWith("initiate-99-");
    }

    @Test
    void createInlineConnection_missingWorkspace_throws() {
        when(workspaces.findState(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.createInlineConnection(
                        99L,
                        IntegrationKind.OUTLINE,
                        new ConnectInitiation.Install(
                                new BearerToken("t", null),
                                "x",
                                new ConnectionConfig.OutlineConfig("https://wiki.example.com", null, null, Set.of())),
                        42L))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldRefuseAWorkspaceCredentialForAReaderOnlyIntegration() {
        when(workspaces.findState(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        var install = new ConnectInitiation.Install(
                new BearerToken("token", null), "file", new ConnectionConfig.FigmaConfig());

        assertThatThrownBy(() -> service.createInlineConnection(17L, IntegrationKind.FIGMA, install, 42L))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(connectionRepository, repairs, registrations, connectionService);
    }

    @Test
    void shouldRejectAnInstallThatWouldSkipTheSourceReconnectLock() {
        when(workspaces.findState(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        String origin = "https://gitlab.example.test";
        var install = new ConnectInitiation.Install(
                new BearerToken("fresh", null),
                origin,
                new ConnectionConfig.GitLabConfig(origin, 42L, null, Set.of(), null));

        assertThatThrownBy(() -> service.createInlineConnection(17L, IntegrationKind.GITLAB, install, 42L))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(connectionRepository, repairs, registrations, connectionService);
    }

    @Test
    void shouldLeaveTheCredentialUntouchedWhenTheConnectionChangesBeforeTheLock() {
        String origin = "https://gitlab.example.test";
        var config = new ConnectionConfig.GitLabConfig(origin, 42L, null, Set.of(), null);
        var workspace = new Workspace();
        workspace.setId(17L);
        var previous = new Connection(workspace, IntegrationKind.GITLAB, origin, config);
        setId(previous, 99L);
        ConnectionFixtures.reachState(previous, IntegrationState.UNINSTALLED);
        long generation = previous.getCredentialsGeneration();
        when(providerNames.displayName(IntegrationKind.GITLAB)).thenReturn("GitLab");
        when(workspaces.findStateForUpdate(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        when(connectionRepository.findByWorkspaceId(17L)).thenReturn(List.of(previous));
        when(connectionRepository.findByWorkspaceIdAndKindAndInstanceKey(17L, IntegrationKind.GITLAB, origin))
                .thenReturn(Optional.of(previous));
        doAnswer(call -> {
                    ReflectionTestUtils.setField(previous, "version", 1L);
                    return null;
                })
                .when(entityManager)
                .refresh(previous);
        var token = new BearerToken("fresh", null);
        var reconnect = new ConnectInitiation.ReconnectSource(token, origin, current -> current);

        assertThatThrownBy(() -> service.createInlineConnection(17L, IntegrationKind.GITLAB, reconnect, 42L))
                .isInstanceOf(TransientDataAccessResourceException.class);

        var order = inOrder(namespaces, workspaces, repairs, connectionRepository, entityManager);
        // The copy fence comes before the workspace row (ProviderSyncLocks).
        order.verify(namespaces).holdBeforeConnection();
        order.verify(workspaces).findStateForUpdate(17L);
        order.verify(repairs).requireAdoptableChange(previous, config, token);
        order.verify(connectionRepository).acquireLifecycleLock(99L, 17L);
        order.verify(entityManager).refresh(previous);
        assertThat(previous.getCredentialsGeneration()).isEqualTo(generation);
        verifyNoInteractions(registrations, connectionService);
    }

    private static void setId(Connection c, long id) {
        ReflectionTestUtils.setField(c, "id", id);
    }
}
