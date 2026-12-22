package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.connections.figma.FigmaConfig;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderNames;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.CredentialReaders;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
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
    private EntityManager entityManager;

    @Mock
    private ProviderNames.Registered providerNames;

    @Mock
    private ProviderResourceRepairs repairs;

    @Mock
    private ProviderResourceRegistrations registrations;

    @Mock
    private SourceProviderNamespaces namespaces;

    @Mock
    private ConnectableKinds connectable;

    @Mock
    private ConnectionDataSweeper dataSweeper;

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
                providerNames,
                ConnectionFixtures.storeCredential(connectionRepository, credentialConverter),
                repairs,
                registrations,
                namespaces,
                connectable,
                dataSweeper);
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
        lenient()
                .when(providerNames.connectableKinds())
                .thenReturn(EnumSet.complementOf(EnumSet.of(IntegrationKind.FIGMA)));
    }

    @Test
    void shouldEraseTheDataOnlyAfterTheConnectionEnded() {
        var connection =
                new Connection(42L, IntegrationKind.OUTLINE, "team-1", new OutlineConfig("https://wiki.example.com"));
        ReflectionTestUtils.setField(connection, "id", 7L);
        var cause = ConnectionLifecycle.Cause.credentialReplaced(7L, 1L);

        service.disconnect(connection, cause, null, locked -> {});

        var order = inOrder(connectionLifecycle, dataSweeper);
        order.verify(connectionLifecycle).disconnect(same(connection), same(cause), isNull(), any());
        order.verify(dataSweeper).eraseNow(42L, 7L);
    }

    @Test
    void catalogShowsTheLiveBindingWithItsOwnCredentialAndHidesTheOtherScm() {
        when(providerNames.connectableKinds())
                .thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB, IntegrationKind.SLACK));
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
                null,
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
                null,
                2L);
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(removed, live));

        when(connectable.all()).thenReturn(Set.of(IntegrationKind.GITHUB));
        assertThat(service.catalog(1L))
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
                                null,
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
                                null,
                                null));
    }

    @Test
    void catalogShowsWhenTheDataOfARemovedConnectionIsErased() {
        var eraseAfter = Instant.EPOCH.plusSeconds(7);
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.SLACK));
        when(providerNames.displayName(IntegrationKind.SLACK)).thenReturn("Slack");
        when(connectionRepository.findSummaryRows(1L))
                .thenReturn(List.of(new SummaryRow(
                        8,
                        IntegrationKind.SLACK,
                        IntegrationState.UNINSTALLED,
                        null,
                        Instant.EPOCH,
                        Instant.EPOCH,
                        false,
                        false,
                        null,
                        Problem.CREDENTIAL_REVOKED,
                        eraseAfter,
                        2L)));

        when(connectable.all()).thenReturn(Set.of(IntegrationKind.SLACK));
        assertThat(service.catalog(1L))
                .singleElement()
                .extracting(IntegrationCatalogEntryDTO::connectionId, IntegrationCatalogEntryDTO::eraseAfter)
                .containsExactly(8L, eraseAfter);
    }

    @Test
    void disabledGitLabKeepsTheRemovedGroupVisibleWithoutOfferingReconnect() {
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITLAB));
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
                null,
                2L);
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(removed));

        when(connectable.all()).thenReturn(Set.of());
        assertThat(service.catalog(1L))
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
                        null,
                        "\"2\""));
    }

    @Test
    void catalogKeepsTheLastRemovedInstallationForRepairAndAllowsAnotherScm() {
        when(providerNames.connectableKinds()).thenReturn(Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB));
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
                null,
                6L);
        when(connectionRepository.findSummaryRows(1L)).thenReturn(List.of(older, latest));

        when(connectable.all()).thenReturn(Set.of(IntegrationKind.GITLAB));
        assertThat(service.catalog(1L))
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
                                null,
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
                                null,
                                "\"5\""));
    }

    @Test
    void findInWorkspaceOrThrow_matchingWorkspace_returns() {
        long workspaceId = 7L;
        Connection c =
                new Connection(workspaceId, IntegrationKind.GITHUB, "100", new GitHubAppConfig(100L, null, null));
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
        Connection c = new Connection(1L, IntegrationKind.GITHUB, "100", new GitHubAppConfig(100L, null, null));
        when(connectionRepository.findById(42L)).thenReturn(Optional.of(c));

        // requested workspace 999 != actual 1
        assertThatThrownBy(() -> service.findInWorkspaceOrThrow(999L, 42L)).isInstanceOf(NoSuchElementException.class);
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
        when(connectionLifecycle.connect(any(Connection.class), any(ConnectInitiation.Inline.class), any()))
                .thenAnswer(inv -> {
                    Connection conn = inv.getArgument(0);
                    ConnectionFixtures.reachState(conn, IntegrationState.ACTIVE);
                    return conn;
                });

        var checked = new ConnectInitiation.Install(
                new BearerToken("ol-test", null), "200", new OutlineConfig("https://wiki.example.com"));
        var inline = service.createInlineConnection(workspaceId, IntegrationKind.OUTLINE, checked, 42L);

        assertThat(inline.created()).isTrue();
        Connection result = inline.connection();
        assertThat(result.getId()).isEqualTo(99L);
        assertThat(result.getKind()).isEqualTo(IntegrationKind.OUTLINE);
        assertThat(result.getInstanceKey()).isEqualTo("200");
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
                        new ConnectInitiation.Install(
                                new BearerToken("t", null), "x", new OutlineConfig("https://wiki.example.com")),
                        42L))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldRefuseAWorkspaceCredentialForAReaderOnlyIntegration() {
        when(workspaces.findStateForUpdate(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        var install = new ConnectInitiation.Install(new BearerToken("token", null), "file", new FigmaConfig());

        assertThatThrownBy(() -> service.createInlineConnection(17L, IntegrationKind.FIGMA, install, 42L))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(connectionRepository, repairs, registrations, connectionLifecycle);
    }

    @Test
    void shouldRejectAnInstallThatWouldSkipTheSourceReconnectLock() {
        when(workspaces.findStateForUpdate(17L))
                .thenReturn(Optional.of(new WorkspaceSummaryQuery.WorkspaceState(17L, "test", "ACTIVE", true)));
        String origin = "https://gitlab.example.test";
        var install = new ConnectInitiation.Install(
                new BearerToken("fresh", null), origin, new GitLabConfig(origin, 42L, null));

        assertThatThrownBy(() -> service.createInlineConnection(17L, IntegrationKind.GITLAB, install, 42L))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(connectionRepository, repairs, registrations, connectionLifecycle);
    }

    @Test
    void shouldLeaveTheCredentialUntouchedWhenTheConnectionChangesBeforeTheLock() {
        String origin = "https://gitlab.example.test";
        var config = new GitLabConfig(origin, 42L, null);
        var workspace = new Workspace();
        workspace.setId(17L);
        var previous = new Connection(workspace.getId(), IntegrationKind.GITLAB, origin, config);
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
        var reconnect = new ConnectInitiation.ReconnectSource(token, origin);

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
        verifyNoInteractions(registrations, connectionLifecycle);
    }

    private static void setId(Connection c, long id) {
        ReflectionTestUtils.setField(c, "id", id);
    }
}
