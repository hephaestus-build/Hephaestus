package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The repositories of a GitHub connection through HTTP, with the scripted GitHub of the shared application. */
class ConnectionRepositoryControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String NAME = "connection-repositories/handbook";
    private static final String NATIVE_ID = "810101";

    @Autowired
    private WebTestClient http;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private ScriptedGitHub gitHub;

    private final JdbcTemplate jdbc = PostgreSQLTestContainer.ownerJdbc();
    private Workspace workspace;
    private long connectionId;

    @BeforeEach
    void connect() {
        workspace = workspace("github-repositories");
        connectionId = connect(workspace, new GitHubPatConfig(null));
    }

    @Test
    @WithAdminUser
    void shouldIncludeTheRepositoryOnceThatGitHubShowsAtTheName() {
        gitHub.repository(NAME, Long.parseLong(NATIVE_ID), "Write the introduction");
        request(HttpMethod.GET, workspace, connectionId, "/available?q=" + NAME)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositories[0].nativeId")
                .isEqualTo(NATIVE_ID)
                .jsonPath("$.repositories[0].name")
                .isEqualTo(NAME);

        include(NATIVE_ID)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results[0].repository.name")
                .isEqualTo(NAME)
                .jsonPath("$.results[0].refusal")
                .doesNotExist();
        var version = version(connectionId);
        include(NATIVE_ID)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results[0].repository")
                .isEqualTo(Map.of("nativeId", NATIVE_ID, "name", NAME));
        assertThat(version(connectionId)).isEqualTo(version);

        request(HttpMethod.GET, workspace, connectionId, "/available?q=" + NAME)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositories")
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRefuseANameThatNowNamesAnotherRepository() {
        gitHub.repository(NAME, 810_102, "Write the introduction");

        include(NATIVE_ID)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results[0].repository")
                .doesNotExist()
                .jsonPath("$.results[0].refusal")
                .isNotEmpty();
        assertThat(monitors.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRefuseARequestThatNamesNoRepositoryOrTooMany() {
        include().expectStatus().isBadRequest().expectBody(Void.class);
        include(" ").expectStatus().isBadRequest().expectBody(Void.class);
        include(IntStream.rangeClosed(1, 21).mapToObj(Integer::toString).toArray(String[]::new))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        request(HttpMethod.GET, workspace, connectionId, "/available")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldEndARepositoryAndRefuseAnOldVersion() {
        seed(connectionId);
        var first = version(connectionId);
        end(workspace, first).expectStatus().isNoContent().expectBody(Void.class);
        end(workspace, first).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(monitors.findByWorkspaceId(workspace.getId())).isEmpty();

        seed(connectionId);
        end(workspace, first).expectStatus().isEqualTo(HttpStatus.CONFLICT).expectBody(Void.class);
        assertThat(monitors.findByWorkspaceId(workspace.getId())).hasSize(1);
    }

    @Test
    @WithAdminUser
    void shouldLeaveTheChoiceToGitHubForTheAppAndKeepWhatAnotherConnectionReads() {
        long app = connect(workspace, new GitHubAppConfig(810199L, null));
        seed(connectionId);
        importRepository();
        request(HttpMethod.GET, workspace, connectionId, "/" + NATIVE_ID)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.ending.removes")
                .isEqualTo(List.of("github.issue", "github.pull_request"));
        seed(app);
        selectBoth(app);

        request(HttpMethod.GET, workspace, app, "")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.chosenInGitHub")
                .isEqualTo(true)
                .jsonPath("$.repositories.length()")
                .isEqualTo(1)
                .jsonPath("$.repositories[0].can")
                .isEqualTo(List.of("act"));
        request(HttpMethod.GET, workspace, app, "/available?q=" + NAME)
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);
        request(HttpMethod.DELETE, workspace, app, "/" + NATIVE_ID + "?version=" + version(app))
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);

        request(HttpMethod.GET, workspace, connectionId, "/" + NATIVE_ID)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repository.can")
                .isEqualTo(List.of("end"))
                .jsonPath("$.ending.removes")
                .isEmpty();
        end(workspace, version(connectionId)).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(monitors.findByWorkspaceId(workspace.getId()))
                .extracting(ConnectedRepository::getConnectionId)
                .containsExactly(app);
    }

    @Test
    @WithAdminUser
    void shouldNotFindTheConnectionOfAnotherWorkspaceOrAnotherTool() {
        seed(connectionId);
        var other = workspace("github-repositories-other");
        request(HttpMethod.GET, other, connectionId, "")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        end(other, version(connectionId)).expectStatus().isNotFound().expectBody(Void.class);
        connectActivitySource(other, ensureGitLabProvider());
        long gitLab = connections
                .findActive(other.getId(), IntegrationKind.GITLAB)
                .orElseThrow()
                .getId();
        request(HttpMethod.GET, other, gitLab, "").expectStatus().isNotFound().expectBody(Void.class);
        assertThat(monitors.findByWorkspaceId(workspace.getId())).hasSize(1);
    }

    @Test
    @WithAdminUser
    void shouldRefuseEachChangeOnceTheConnectionHasEnded() {
        seed(connectionId);
        var connection = connections.findById(connectionId).orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(connection);

        request(HttpMethod.GET, workspace, connectionId, "")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositories[0].can")
                .doesNotExist();
        include(NATIVE_ID).expectStatus().isEqualTo(HttpStatus.CONFLICT).expectBody(Void.class);
        end(workspace, version(connectionId))
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldLetAnAdminChooseWhichConnectionActsInASharedRepository() {
        long second = connect(workspace, new GitHubAppConfig(810200L, null));
        seed(connectionId);
        importRepository();
        expectActing(connectionId, true, List.of("end"));
        seed(second);
        selectBoth(second);

        request(HttpMethod.GET, workspace, connectionId, "")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositories[0].alsoReadBy")
                .isEqualTo(List.of((int) second))
                .jsonPath("$.repositories[0].acting")
                .isEqualTo(true);
        expectActing(second, false, List.of("act"));

        for (int i = 0; i < 2; i++)
            act(second, "{\"acting\": true}")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.acting")
                    .isEqualTo(true);
        expectActing(connectionId, false, List.of("act", "end"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE workspace_id=? AND entity_type='REPOSITORY_CONNECTION'",
                        Long.class,
                        workspace.getId()))
                .isEqualTo(1L);
        // The second request repeated the choice.
        AuditedRequestCheck.acceptUnchanged(ConnectionRepositoryController.class, "updateConnectionRepository");

        act(connectionId, "{\"acting\": true}").expectStatus().isOk().expectBody(Void.class);
        expectActing(connectionId, true, List.of("end"));
        expectActing(second, false, List.of("act"));

        act(connectionId, "{\"acting\": false}").expectStatus().isBadRequest().expectBody(Void.class);
        act(connectionId, "{}").expectStatus().isBadRequest().expectBody(Void.class);
    }

    private void expectActing(long connectionId, boolean acting, List<String> can) {
        request(HttpMethod.GET, workspace, connectionId, "/" + NATIVE_ID)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repository.acting")
                .isEqualTo(acting)
                .jsonPath("$.repository.can")
                .isEqualTo(can);
    }

    private WebTestClient.ResponseSpec act(long connectionId, String body) {
        return http.patch()
                .uri(
                        "/workspaces/{slug}/connections/{id}/repositories/{nativeId}",
                        workspace.getWorkspaceSlug(),
                        connectionId,
                        NATIVE_ID)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private void selectBoth(long second) {
        long repository = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM github.repository WHERE name_with_owner=?", Long.class, NAME));
        StoredWorkFixtures.selectPlace(workspace.getId(), connectionId, repository);
        StoredWorkFixtures.selectPlace(workspace.getId(), second, repository);
    }

    private void importRepository() {
        jdbc.update("""
                INSERT INTO github.repository(server_id,native_id,name,name_with_owner,html_url,is_private,is_archived,is_disabled,visibility)
                SELECT server_id,native_id,'work',name_with_owner,'https://example.test/work',false,false,false,'PUBLIC'
                FROM github.connected_repository WHERE workspace_id=?
                """, workspace.getId());
        jdbc.update(
                "UPDATE github.connected_repository SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                workspace.getId());
    }

    @Test
    @WithAdminUser
    void shouldShowOnlyNameAndNativeIdWhenTheAdminCannotReadTheRepository() {
        seed(connectionId);
        importRepository();
        importIssue(1, "2023-04-05T06:07:08Z", null);
        jdbc.update("UPDATE github.repository SET is_private=true, visibility='PRIVATE' WHERE name_with_owner=?", NAME);
        request(HttpMethod.GET, workspace, connectionId, "")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositories[0]")
                .isEqualTo(Map.of("nativeId", NATIVE_ID, "name", NAME));
        request(HttpMethod.GET, workspace, connectionId, "/" + NATIVE_ID)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldNameTheStateAndAFailureWithoutTheStoredError() {
        seed(connectionId);
        importRepository();
        var monitor = monitors.findByWorkspaceId(workspace.getId()).getFirst();
        request(HttpMethod.GET, workspace, connectionId, "")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositories[0].state")
                .isEqualTo("importing");
        monitor.setRecentSyncError("Could not read the issue Salary plan");
        monitors.saveAndFlush(monitor);

        var body = request(HttpMethod.GET, workspace, connectionId, "")
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).contains("\"failed\"").doesNotContain("Salary plan");
    }

    @Test
    @WithAdminUser
    void shouldSayHowFarBackTheWorkGoesOnceTheOlderWorkIsImported() {
        seed(connectionId);
        importRepository();
        var monitor = monitors.findByWorkspaceId(workspace.getId()).getFirst();
        expectHistorySince(null);
        importIssue(1, "2023-04-05T06:07:08Z", null);
        importIssue(2, "2022-01-02T03:04:05Z", "2024-01-01T00:00:00Z");
        importIssue(3, "2024-05-06T07:08:09Z", null);
        monitor.setIssueBackfillHighWaterMark(3);
        monitor.setIssueBackfillCheckpoint(0);
        monitor.setPullRequestBackfillHighWaterMark(9);
        monitor.setPullRequestBackfillCheckpoint(4);
        monitor = monitors.saveAndFlush(monitor);
        expectHistorySince(null);

        monitor.setPullRequestBackfillCheckpoint(0);
        monitors.saveAndFlush(monitor);
        expectHistorySince("2023-04-05T06:07:08Z");
    }

    /** The list and the detail read the same row in two ways. */
    private void expectHistorySince(@Nullable String since) {
        var inList = request(HttpMethod.GET, workspace, connectionId, "")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repositories[0].historySince");
        var inDetail = request(HttpMethod.GET, workspace, connectionId, "/" + NATIVE_ID)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.repository.historySince");
        if (since == null) {
            inList.doesNotExist();
            inDetail.doesNotExist();
        } else {
            inList.isEqualTo(since);
            inDetail.isEqualTo(since);
        }
    }

    private void importIssue(int number, String createdAt, @Nullable String deletedAt) {
        jdbc.update("""
                INSERT INTO github.issue(native_id,server_id,repository_id,number,title,state,created_at,deleted_at,html_url,is_locked,comments_count)
                SELECT ?,r.server_id,r.id,?,'Handbook','OPEN',?::timestamptz,?::timestamptz,'https://example.test/work/issues',false,0
                FROM github.repository r JOIN github.connected_repository m ON m.native_id=r.native_id AND m.server_id=r.server_id
                WHERE m.workspace_id=?
                """, 810_300L + number, number, createdAt, deletedAt, workspace.getId());
    }

    private Workspace workspace(String name) {
        var slug = name + "-" + System.nanoTime();
        var created = createWorkspace(slug, "GitHub repositories", slug, AccountType.ORG, persistUser(slug + "-owner"));
        ensureAdminMembership(created);
        return created;
    }

    private long connect(Workspace workspace, GitHubPatConfig config) {
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, config);
        connection.setCredentials(new BearerToken("test-token", null), credentials);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long id = connections.saveAndFlush(connection).getId();
        // Activation registers the server of the connection.
        WorkFixtures.registerServer(workspace.getId(), id);
        return id;
    }

    private long connect(Workspace workspace, GitHubAppConfig config) {
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, config);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long id = connections.saveAndFlush(connection).getId();
        // Activation registers the server of the connection.
        WorkFixtures.registerServer(workspace.getId(), id);
        return id;
    }

    private ConnectedRepository seed(long connectionId) {
        return monitors.saveAndFlush(connectedRepository(workspace, connectionId, NAME, Long.parseLong(NATIVE_ID)));
    }

    private String version(long connectionId) {
        return monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspace.getId(), connectionId, NAME)
                .orElseThrow()
                .getId()
                .toString();
    }

    private WebTestClient.ResponseSpec include(String... nativeIds) {
        return http.post()
                .uri("/workspaces/{slug}/connections/{id}/repositories", workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "repositories",
                        Arrays.stream(nativeIds)
                                .map(id -> Map.of("nativeId", id, "name", NAME))
                                .toList()))
                .exchange();
    }

    private WebTestClient.ResponseSpec end(Workspace workspace, String version) {
        return request(HttpMethod.DELETE, workspace, connectionId, "/" + NATIVE_ID + "?version=" + version);
    }

    private WebTestClient.ResponseSpec request(HttpMethod method, Workspace workspace, long connectionId, String rest) {
        return http.method(method)
                .uri(
                        "/workspaces/{slug}/connections/{id}/repositories" + rest,
                        workspace.getWorkspaceSlug(),
                        connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }
}
