package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.GitHubInstallationRepositoriesEventHandler;
import de.tum.cit.aet.hephaestus.work.scm.github.installation.GitHubInstallationTargetEventHandler;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Every GitHub installation path leaves a purged workspace as it is: its row does not change, and no path creates
 * another workspace in its place. The installation events arrive through the real handlers and the startup
 * reconciliation through the real reconciler; only GitHub itself is a fixture.
 */
@ResourceLock(
        value = "github.connect.attempts",
        mode = ResourceAccessMode.READ) // An open one holds every installation back.
class GitHubPurgedWorkspaceIntegrationTest extends BaseIntegrationTest {
    private final long gitHubId = Unique.id();
    private final long accountId = Unique.id();
    private final String login = Unique.name("HephaestusTest");

    private final GitHubAppTokenService appTokens = mock(GitHubAppTokenService.class);

    private GitHubInstallationEventHandler installations;

    @Autowired
    private GitHubInstallationRepositoriesEventHandler repositories;

    @Autowired
    private GitHubInstallationTargetEventHandler targets;

    @Autowired
    private WorkspaceSetup workspaceSetup;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private InstallationConnections installationConnections;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycleService;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        // An attempt that an earlier test left open would hold a new installation back.
        jdbc.update("DELETE FROM oauth_state_nonce WHERE kind = 'GITHUB'");
        IdentityProviderFixtures.gitHub(identityProviders);
        installations = new GitHubInstallationEventHandler(binding, workspaceSetup, appTokens);
    }

    /** No event changes the workspace, so all of them ask one. The uninstall comes last, because it ends the rest. */
    @Test
    void shouldKeepAPurgedWorkspaceWhateverGitHubReportsAboutItsInstallation() throws Exception {
        long installation = installationId(installationEvent("installation.created"));
        var purged = purgedWorkspace(installation);
        var reports = new LinkedHashMap<String, ThrowingCallable>();
        reports.put("created", () -> handle(installations, withInstallation("installation.created", installation)));
        reports.put("unsuspended", () -> {
            when(appTokens.isInstallationSuspended(installation)).thenReturn(false);
            handle(installations, withInstallation("installation.unsuspend", installation));
        });
        reports.put("suspended", () -> {
            when(appTokens.isInstallationSuspended(installation)).thenReturn(true);
            handle(installations, withInstallation("installation.suspend", installation));
        });
        reports.put(
                "repositories added",
                () -> handle(
                        repositories,
                        ProviderEvents.event(
                                "github.?.?.installation_repositories",
                                resource("installation_repositories.added", installation))));
        reports.put(
                "repositories removed",
                () -> handle(
                        repositories,
                        ProviderEvents.event(
                                "github.?.?.installation_repositories",
                                resource("installation_repositories.removed", installation))));
        reports.put(
                "account renamed",
                () -> handle(
                        targets,
                        ProviderEvents.event(
                                "github.?.?.installation_target", resource("installation_target", installation))));
        reports.put(
                "active at server start", () -> reconciler(installation, false).ensureGitHubAppInstallations());
        reports.put(
                "suspended at server start",
                () -> reconciler(installation, true).ensureGitHubAppInstallations());
        reports.put("deleted", () -> handle(installations, withInstallation("installation.deleted", installation)));

        reports.forEach((name, report) -> {
            assertThatCode(report).as(name).doesNotThrowAnyException();
            assertUnchanged(name, purged);
        });
    }

    @Test
    void startupRecordsBothPausesAndOnlyClearsGitHubsPause() throws Exception {
        var event = installationEvent("installation.created");
        long installationId = installationId(event);
        when(appTokens.isInstallationSuspended(installationId)).thenReturn(false);
        handle(installations, event);
        var workspace = installationConnections
                .findWorkspaceId(installationId)
                .flatMap(workspaceRepository::findById)
                .orElseThrow();
        workspace.suspend();
        workspaceRepository.saveAndFlush(workspace);

        reconciler(installationId, true).ensureGitHubAppInstallations();

        var both = installationConnections
                .findWorkspaceId(installationId)
                .flatMap(workspaceRepository::findById)
                .orElseThrow();
        assertThat(both.getSuspendedByProviderAt()).isNotNull();
        assertThat(both.getSuspendedByAdminAt()).isNotNull();

        reconciler(installationId, false).ensureGitHubAppInstallations();
        handle(installations, event);

        var paused = installationConnections
                .findWorkspaceId(installationId)
                .flatMap(workspaceRepository::findById)
                .orElseThrow();
        assertThat(paused.getSuspendedByAdminAt()).isEqualTo(both.getSuspendedByAdminAt());
        assertThat(paused.getSuspendedByProviderAt()).isNull();
        assertThat(paused.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
    }

    /**
     * The installation's workspace, created by its installation event as GitHub sends it and purged by its owner,
     * with its row as it is now.
     */
    private Purged purgedWorkspace(long installationId) throws Exception {
        when(appTokens.isInstallationSuspended(installationId)).thenReturn(false);
        handle(installations, withInstallation("installation.created", installationId));
        var created = installationConnections
                .findWorkspaceId(installationId)
                .flatMap(workspaceRepository::findById)
                .orElseThrow();
        long id = Objects.requireNonNull(created.getId());
        workspaceLifecycleService.purgeWorkspace(created.getWorkspaceSlug());
        assertThat(row(id)).containsEntry("status", "PURGED");
        return new Purged(id, installationId, row(id), workspacesOf(installationId, row(id).get("account_login")));
    }

    private GitHubInstallationEventDTO withInstallation(String name, long installationId) throws Exception {
        return objectMapper.readValue(resource(name, installationId), GitHubInstallationEventDTO.class);
    }

    private String resource(String name, long installationId) throws Exception {
        var event = (ObjectNode) objectMapper.readTree(resource(name));
        ((ObjectNode) event.get("installation")).put("id", installationId);
        return objectMapper.writeValueAsString(event);
    }

    private void assertUnchanged(String report, Purged purged) {
        assertThat(row(purged.id()))
                .as(report)
                .containsEntry("status", "PURGED")
                .isEqualTo(purged.row());
        assertThat(workspacesOf(purged.installationId(), purged.row().get("account_login")))
                .as(report)
                .isEqualTo(purged.workspaces());
    }

    /** The startup reconciliation, with GitHub answering that the App has this one installation. */
    private GitHubInstallationReconciler reconciler(long installationId, boolean suspended) {
        var tokens = mock(GitHubAppTokenService.class);
        when(tokens.isAppConfigured()).thenReturn(true);
        when(tokens.isInstallationMarkedSuspended(anyLong())).thenReturn(false);
        String app = """
                {"id": 1, "name": "Hephaestus", "slug": "hephaestus", "owner": {"login": "HephaestusTest"}}""";
        String installation = """
                [{"id": %d, "repository_selection": "all", "suspended_at": %s,
                  "account": {"id": %d, "login": "%s", "type": "Organization",
                              "avatar_url": "https://avatars.githubusercontent.com/u/%d?v=4"}}]""".formatted(
                        installationId, suspended ? "\"2026-11-01T00:00:00Z\"" : "null", accountId, login, accountId);
        ExchangeFilterFunction github = (request, _) -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(request.url().getPath().endsWith("/installations") ? installation : app)
                .build());
        return new GitHubInstallationReconciler(tokens, binding, workspaceService, GitHubAppCallsFixture.over(github));
    }

    private Map<String, @Nullable Object> row(long id) {
        return jdbc.queryForMap("SELECT * FROM workspace WHERE id = ?", id);
    }

    /** The workspaces of this installation or its account: a replacement for the purged one would be among them. */
    private List<Long> workspacesOf(long installationId, @Nullable Object accountLogin) {
        return jdbc.query("""
                SELECT id FROM workspace
                WHERE account_login = ?
                   OR id IN (SELECT workspace_id FROM connection WHERE github_installation_id = ?)
                ORDER BY id""", (row, number) -> row.getLong("id"), accountLogin, installationId);
    }

    private GitHubInstallationEventDTO installationEvent(String name) throws Exception {
        return objectMapper.readValue(resource(name), GitHubInstallationEventDTO.class);
    }

    /** The payload that GitHub sent, about an installation and an organization of this test. */
    private String resource(String name) throws Exception {
        return new ClassPathResource("github/" + name + ".json")
                .getContentAsString(StandardCharsets.UTF_8)
                .replaceAll("78180416|78181208|85578532", Long.toString(gitHubId))
                .replace("215361191", Long.toString(accountId))
                .replace("HephaestusTest", login);
    }

    private static long installationId(GitHubInstallationEventDTO event) {
        return Objects.requireNonNull(event.installation()).id();
    }

    private record Purged(long id, long installationId, Map<String, @Nullable Object> row, List<Long> workspaces) {}
}
