package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.audit.ConfigAuditRows;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.AcrossWorkspaces;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The projects of a GitLab connection through HTTP, with the stops and the kept work in the database. */
class ConnectionProjectControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String PATH = "course/group/handbook";
    private static final long NATIVE_ID = 820_101;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedProjects connectedProjects;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private long connectionId;

    @BeforeEach
    void connect() {
        workspace = workspace("gitlab-projects");
        connectionId = connection(workspace);
    }

    @Test
    @WithAdminUser
    void shouldKeepTheWorkOfAPausedProjectUntilItsEnd() {
        var other = workspace("gitlab-projects-other");
        long otherConnection = connection(other);
        importProject();
        String read = include(workspace, connectionId);
        include(other, otherConnection);
        expectConflict(end(workspace, read));

        for (int i = 0; i < 2; i++)
            patch("/" + NATIVE_ID, "{\"paused\": true}")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.state")
                    .isEqualTo("paused")
                    .jsonPath("$.group")
                    .isEqualTo("course/group")
                    .jsonPath("$.can")
                    .isEqualTo(List.of("resume", "end"));
        expectConflict(end(workspace, read));
        request(HttpMethod.GET, workspace, connectionId, "/" + NATIVE_ID)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.ending.keeps")
                .isEqualTo(List.of(
                        "The work stays in GitLab.",
                        "Comments that Hephaestus already wrote stay in GitLab, and Hephaestus can’t remove them later.",
                        "To delete nothing, leave the project paused."));

        String paused = version();
        end(workspace, paused).expectStatus().isNoContent().expectBody(Void.class);
        end(workspace, paused).expectStatus().isNoContent().expectBody(Void.class);
        expectNoProject();
        assertThat(ConfigAuditRows.of(jdbc, workspace.getId(), "STOPPED_PROJECT_WORK"))
                .singleElement()
                .satisfies(row -> assertThat(row.entityId()).isEqualTo(Long.toString(NATIVE_ID)));
        // A pause is not recorded, and the second end changed nothing.
        AuditedRequestCheck.acceptUnchanged(ConnectionProjectController.class, "updateConnectionProject");
        AuditedRequestCheck.acceptUnchanged(ConnectionProjectController.class, "endConnectionProject");
        assertThat(connected.findAllByWorkspaceId(other.getId())).hasSize(1);
        assertThat(AcrossWorkspaces.all(projects)).hasSize(1);
    }

    @Test
    @WithAdminUser
    void shouldEndAProjectThatWasNeverImportedWithoutAPause() {
        String version = include(workspace, connectionId);
        request(HttpMethod.GET, workspace, connectionId, "/" + NATIVE_ID)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.project.can")
                .isEqualTo(List.of("end"))
                .jsonPath("$.ending.removes")
                .isEqualTo(List.of("gitlab.work_item", "gitlab.merge_request"));

        end(workspace, version).expectStatus().isNoContent().expectBody(Void.class);
        expectNoProject();
        // No work was removed, so there is nothing to record.
        AuditedRequestCheck.acceptUnchanged(ConnectionProjectController.class, "endConnectionProject");
    }

    @Test
    @WithAdminUser
    void shouldRememberWhetherNewProjectsAreIncluded() {
        for (boolean choice : new boolean[] {false, true}) {
            patch("", "{\"newProjects\": " + choice + "}")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.newProjects")
                    .isEqualTo(choice);
            request(HttpMethod.GET, workspace, connectionId, "")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.newProjects")
                    .isEqualTo(choice);
        }
    }

    @Test
    @WithAdminUser
    void shouldRefuseARequestThatSaysNothingOrTooMuch() {
        include(workspace, connectionId);
        expectBadRequest(patch("", "{}"));
        expectBadRequest(patch("/" + NATIVE_ID, "{}"));
        expectBadRequest(patch("/" + NATIVE_ID, "{\"acting\": false}"));
        expectBadRequest(patch("/" + NATIVE_ID, "{\"paused\": true, \"acting\": true}"));
        expectBadRequest(post(0));
        expectBadRequest(post(21));
        expectBadRequest(request(HttpMethod.DELETE, workspace, connectionId, "/" + NATIVE_ID));
        assertThat(connected.findAllByWorkspaceId(workspace.getId())).hasSize(1);
    }

    @Test
    @WithAdminUser
    void shouldNotFindTheConnectionOfAnotherWorkspaceOrAnotherTool() {
        String version = include(workspace, connectionId);
        var other = workspace("gitlab-projects-other");
        expectNotFound(request(HttpMethod.GET, other, connectionId, ""));
        expectNotFound(end(other, version));
        connectActivitySource(other, ensureGitHubProvider());
        long gitHub = connections
                .findActive(other.getId(), IntegrationKind.GITHUB)
                .orElseThrow()
                .getId();
        expectNotFound(request(HttpMethod.GET, other, gitHub, ""));
        assertThat(connected.findAllByWorkspaceId(workspace.getId())).hasSize(1);
    }

    @Test
    @WithAdminUser
    void shouldRefuseEachChangeOnceTheConnectionHasEnded() {
        String version = include(workspace, connectionId);
        var connection = connections.findById(connectionId).orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(connection);

        request(HttpMethod.GET, workspace, connectionId, "")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.projects[0].can")
                .isEmpty();
        expectConflict(post(1));
        expectConflict(patch("", "{\"newProjects\": true}"));
        expectConflict(patch("/" + NATIVE_ID, "{\"paused\": true}"));
        expectConflict(end(workspace, version));
        expectConflict(request(HttpMethod.GET, workspace, connectionId, "/available"));
    }

    @Test
    @WithAdminUser
    void shouldNameTheStateAndAFailureWithoutTheStoredError() {
        include(workspace, connectionId);
        request(HttpMethod.GET, workspace, connectionId, "")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.projects[0].state")
                .isEqualTo("importing");
        var project = connected.findAllByWorkspaceId(workspace.getId()).getFirst();
        project.setRecentSyncError("Could not read the issue Salary plan");
        connected.saveAndFlush(project);

        var body = request(HttpMethod.GET, workspace, connectionId, "")
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).contains("\"failed\"").doesNotContain("Salary plan");
    }

    private Workspace workspace(String name) {
        var slug = name + "-" + System.nanoTime();
        var created = createWorkspace(slug, "GitLab projects", slug, AccountType.ORG, persistUser(slug + "-owner"));
        ensureAdminMembership(created);
        return created;
    }

    private long connection(Workspace workspace) {
        connectActivitySource(workspace, ensureGitLabProvider());
        return connections
                .findActive(workspace.getId(), IntegrationKind.GITLAB)
                .orElseThrow()
                .getId();
    }

    private void importProject() {
        var project = new Project();
        project.setNativeId(NATIVE_ID);
        project.setServerId(Objects.requireNonNull(ensureGitLabProvider().getId()));
        project.setName("handbook");
        project.setPathWithNamespace(PATH);
        projects.saveAndFlush(project);
    }

    /** Includes the project as a sync does, which also indexes an imported project. Returns its version. */
    private String include(Workspace workspace, long connectionId) {
        long id = Objects.requireNonNull(transactions.execute(status -> connectedProjects
                .add(workspace.getId(), connectionId, PATH, NATIVE_ID)
                .orElseThrow()
                .id()));
        syncTargets.reconcileSyncTargetIdentity(id, NATIVE_ID, PATH);
        return Long.toString(id);
    }

    private String version() {
        var detail = request(HttpMethod.GET, workspace, connectionId, "/" + NATIVE_ID)
                .expectStatus()
                .isOk()
                .expectBody(ConnectionProjectDetailDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(detail).project().version();
    }

    private void expectNoProject() {
        request(HttpMethod.GET, workspace, connectionId, "")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.projects")
                .isEmpty();
    }

    private static void expectConflict(WebTestClient.ResponseSpec response) {
        response.expectStatus().isEqualTo(HttpStatus.CONFLICT).expectBody(Void.class);
    }

    private static void expectBadRequest(WebTestClient.ResponseSpec response) {
        response.expectStatus().isBadRequest().expectBody(Void.class);
    }

    private static void expectNotFound(WebTestClient.ResponseSpec response) {
        response.expectStatus().isNotFound().expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec end(Workspace workspace, String version) {
        return request(HttpMethod.DELETE, workspace, connectionId, "/" + NATIVE_ID + "?version=" + version);
    }

    private WebTestClient.ResponseSpec post(int count) {
        var wanted = IntStream.rangeClosed(1, count)
                .mapToObj(id -> Map.of("nativeId", Integer.toString(id), "path", PATH))
                .toList();
        return send(HttpMethod.POST, "", Map.of("projects", wanted));
    }

    private WebTestClient.ResponseSpec patch(String rest, String body) {
        return send(HttpMethod.PATCH, rest, body);
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, String rest, Object body) {
        return http.method(method)
                .uri("/workspaces/{slug}/connections/{id}/projects" + rest, workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec request(HttpMethod method, Workspace workspace, long connectionId, String rest) {
        return http.method(method)
                .uri("/workspaces/{slug}/connections/{id}/projects" + rest, workspace.getWorkspaceSlug(), connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }
}
