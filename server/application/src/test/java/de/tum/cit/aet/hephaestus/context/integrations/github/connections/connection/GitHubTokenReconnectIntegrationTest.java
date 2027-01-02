package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDetailDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateConnectionResultDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationCatalogEntryDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationNextAction;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.GitHubDataSyncService;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.groupdetail.ProductItemDirectoryQuery;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceRequest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.reactive.server.WebTestClient;

/** A workspace that reads GitHub with a token. This instance has no GitHub App that could be installed instead. */
class GitHubTokenReconnectIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final long ACCOUNT_ID = 9_801L;

    @Autowired
    private ScriptedGitHub gitHub;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private GitHubDataSyncService sync;

    @Autowired
    private ProductItemDirectoryQuery directory;

    private Workspace workspace;
    private long connectionId;

    @BeforeEach
    void createAWorkspaceThatUsesAToken() {
        gitHub.account(ACCOUNT_ID, "acme");
        workspace = createTokenWorkspace(
                "token-team",
                "Token team",
                "acme",
                new GitHubPatConfig(null, ACCOUNT_ID),
                "ghp_first",
                persistUser("token-owner"));
        ensureAdminMembership(workspace);
        connectionId = Objects.requireNonNull(connection().getId());
    }

    @Test
    @WithAdminUser
    void shouldConnectTheSameConnectionAgainWithANewToken() {
        disconnect();
        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        byte[] firstToken = connection().getCredentialsEncrypted();
        assertThat(gitHubInTheCatalog().nextAction()).isEqualTo(IntegrationNextAction.RECONNECT);

        long admin = Objects.requireNonNull(ensureAdminMembership(workspace).getAccountId());
        assertCredentialRefusal(
                webTestClient
                        .post()
                        .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                        .bodyValue(
                                new ConnectGitHubRequestDTO(ConnectGitHubRequestDTO.KIND, "ghp_second", connectionId)),
                admin,
                "WORKSPACE_TOKEN_CONNECTION");
        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection().getCredentialsEncrypted()).isEqualTo(firstToken);

        var connected = reconnect("ghp_second")
                .expectStatus()
                .isOk()
                .expectBody(CreateConnectionResultDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(Objects.requireNonNull(Objects.requireNonNull(connected).connection())
                        .id())
                .isEqualTo(connectionId);
        assertThat(connection().getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(connection().getCredentialsEncrypted()).isNotNull().isNotEqualTo(firstToken);
        assertThat(gitHubInTheCatalog().nextAction()).isEqualTo(IntegrationNextAction.SYNC);
    }

    @Test
    @WithAdminUser
    void shouldReachTheInstallationCheckWithoutARecentSignInWhenNoTokenWasEntered() {
        long admin = Objects.requireNonNull(ensureAdminMembership(workspace).getAccountId());
        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-stale-member-" + admin))
                .bodyValue(new ConnectGitHubRequestDTO(ConnectGitHubRequestDTO.KIND, null, null))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.detail")
                .value(String.class, detail -> assertThat(detail).contains("GitHub App installation"));
    }

    @Test
    @WithAdminUser
    void shouldStayDisconnectedWhenGitHubRefusesTheNewToken() {
        disconnect();
        // A disconnect keeps the last token for the cleanup at the provider.
        byte[] firstToken = connection().getCredentialsEncrypted();
        gitHub.refuseToken("ghp_refused");

        reconnect("ghp_refused").expectStatus().isEqualTo(422).expectBody(Void.class);

        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection().getCredentialsEncrypted()).isEqualTo(firstToken);
    }

    /** The login that the workspace stored is free after a rename, so another account can have it now. */
    @Test
    @WithAdminUser
    void shouldFollowTheAccountToItsNewLogin() {
        assertThat(connection().getConfig()).isEqualTo(new GitHubPatConfig(null, ACCOUNT_ID));
        disconnect();
        gitHub.account(ACCOUNT_ID, "acme-labs");
        gitHub.account(ACCOUNT_ID + 1, "acme");

        reconnect("ghp_second").expectStatus().isOk().expectBody(Void.class);

        assertThat(workspaces.findById(workspace.getId()).orElseThrow().getAccountLogin())
                .isEqualTo("acme");
        assertThat(connection().getDisplayName()).isEqualTo("acme-labs");
        var root = Objects.requireNonNull(connection().getRoot());
        assertThat(root.nativeId()).isEqualTo(ACCOUNT_ID);
        assertThat(root.path()).isEqualTo("acme-labs");
        assertThat(connection().getConfig()).isEqualTo(new GitHubPatConfig(null, ACCOUNT_ID));
    }

    @Test
    @WithAdminUser
    void shouldStayDisconnectedWhenGitHubNoLongerHasTheAccount() {
        disconnect();
        gitHub.deleteAccount(ACCOUNT_ID);
        gitHub.account(ACCOUNT_ID + 1, "acme");

        reconnect("ghp_second").expectStatus().isEqualTo(422).expectBody(Void.class);

        assertThat(connection().getState()).isEqualTo(ConnectionState.DISCONNECTED);
    }

    /** This server has no copy of either repository before the workspace adds it. */
    @Test
    @WithAdminUser
    void shouldReadARepositoryThatAnAdminAddsBeforeAndAfterTheReconnect() {
        gitHub.repository("acme/first", 9_811L, "Synthetic issue before the disconnect");
        gitHub.repository("acme/second", 9_821L, "Synthetic issue after the reconnect");
        add("acme/first", 9_811L);
        syncAdded("acme/first", 9_811L, "Synthetic issue before the disconnect");

        disconnect();
        reconnect("ghp_second").expectStatus().isOk().expectBody(Void.class);
        add("acme/second", 9_821L);

        syncAdded("acme/second", 9_821L, "Synthetic issue after the reconnect");
    }

    private void add(String repository, long nativeId) {
        assertThat(repositories.findByNameWithOwner(repository)).isEmpty();
        webTestClient
                .post()
                .uri("/workspaces/{slug}/connections/{id}/repositories", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "repositories", List.of(Map.of("nativeId", Long.toString(nativeId), "name", repository))))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results[0].repository.name")
                .isEqualTo(repository);
    }

    /** The add starts no sync in a test, so this runs the one that it starts on a server. */
    private void syncAdded(String repository, long nativeId, String title) {
        var monitor = monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspace.getId(), connectionId, repository)
                .orElseThrow();
        assertThat(monitor.getNativeId()).isEqualTo(nativeId);

        // A sync run is a job of the workspace.
        assertThat(OrganizationJobs.workspace(workspace.getId())
                        .call(() -> sync.syncAddedTarget(
                                syncTargets.findSyncTargetById(monitor.getId()).orElseThrow())))
                .isTrue();

        assertThat(repositories.findByNameWithOwner(repository))
                .hasValueSatisfying(mirror -> assertThat(mirror.getNativeId()).isEqualTo(nativeId));
        var admin = userRepository
                .findByLoginAndServerId("admin", monitor.getServerId())
                .orElseThrow();
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(workspace.getId(), monitor.getId(), nativeId, monitor.getServerId()),
                new ReaderListing.Listed(Set.of(admin.getNativeId())));
        var previous = SecurityContextHolder.getContext();
        try {
            WorkspaceRequest.run(
                    accountId(admin),
                    workspace,
                    WorkspaceRole.ADMIN,
                    () -> assertThat(directory.list(workspace.getId(), null, PageRequest.of(0, 100)))
                            .extracting(item -> item.reference() instanceof ProviderReference.Visible visible
                                    ? visible.title()
                                    : null)
                            .contains(title));
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private Connection connection() {
        var stored = connections.findByWorkspaceId(workspace.getId());
        assertThat(stored).hasSize(1);
        return stored.getFirst();
    }

    private void disconnect() {
        var read = webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionDetailDTO.class)
                .returnResult()
                .getResponseBody();
        webTestClient
                .delete()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .header(HttpHeaders.IF_MATCH, Objects.requireNonNull(read).etag())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    private IntegrationCatalogEntryDTO gitHubInTheCatalog() {
        var catalog = webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/catalog", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(IntegrationCatalogEntryDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(catalog).stream()
                .filter(entry -> Objects.equals(entry.connectionId(), connectionId))
                .findFirst()
                .orElseThrow();
    }

    private WebTestClient.ResponseSpec reconnect(String token) {
        return webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new ConnectGitHubRequestDTO(ConnectGitHubRequestDTO.KIND, token, connectionId))
                .exchange();
    }
}
