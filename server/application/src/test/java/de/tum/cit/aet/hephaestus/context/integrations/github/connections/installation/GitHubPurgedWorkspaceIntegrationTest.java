package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.GitHubInstallationRepositoriesEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.GitHubInstallationTargetEventHandler;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Every GitHub installation path leaves a purged workspace as it is: its row does not change, and no path creates
 * another workspace in its place. The installation events arrive through the real handlers and the startup
 * reconciliation through the real reconciler; only GitHub itself is a fixture.
 */
class GitHubPurgedWorkspaceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private final GitHubAppTokenService appTokens = mock(GitHubAppTokenService.class);

    private GitHubInstallationEventHandler installations;

    @Autowired
    private GitHubInstallationRepositoriesEventHandler repositories;

    @Autowired
    private GitHubInstallationTargetEventHandler targets;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycleService;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        if (identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty()) {
            identityProviders.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com"));
        }
        installations = new GitHubInstallationEventHandler(binding, appTokens);
    }

    @Test
    void shouldKeepAPurgedWorkspaceWhenItsInstallationIsCreatedAgain() throws Exception {
        var event = installationEvent("installation.created");
        var purged = purgedWorkspace(installationId(event));

        handleOn(purged.id(), purged.connection(), installations, event);

        assertUnchanged(purged);
    }

    @Test
    void shouldKeepAPurgedWorkspaceWhenGitHubUnsuspendsItsInstallation() throws Exception {
        var event = installationEvent("installation.unsuspend");
        var purged = purgedWorkspace(installationId(event));
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(false);

        handleOn(purged.id(), purged.connection(), installations, event);

        assertUnchanged(purged);
    }

    @Test
    void shouldKeepAPurgedWorkspaceWhenGitHubSuspendsItsInstallation() throws Exception {
        var event = installationEvent("installation.suspend");
        var purged = purgedWorkspace(installationId(event));
        when(appTokens.isInstallationSuspended(installationId(event))).thenReturn(true);

        handleOn(purged.id(), purged.connection(), installations, event);

        assertUnchanged(purged);
    }

    @Test
    void shouldKeepAPurgedWorkspaceWhenItsInstallationIsDeletedAgain() throws Exception {
        var event = installationEvent("installation.deleted");
        var purged = purgedWorkspace(installationId(event));

        handleOn(purged.id(), purged.connection(), installations, event);

        assertUnchanged(purged);
    }

    @Test
    void shouldKeepAPurgedWorkspaceWhenRepositoriesAreAddedToItsInstallation() throws Exception {
        var event = resource("installation_repositories.added");
        var purged = purgedWorkspace(installationOf(event));

        handle(repositories, ProviderEvents.event("github.?.?.installation_repositories", event));

        assertUnchanged(purged);
    }

    @Test
    void shouldKeepAPurgedWorkspaceWhenRepositoriesAreRemovedFromItsInstallation() throws Exception {
        var event = resource("installation_repositories.removed");
        var purged = purgedWorkspace(installationOf(event));

        handle(repositories, ProviderEvents.event("github.?.?.installation_repositories", event));

        assertUnchanged(purged);
    }

    @Test
    void shouldKeepAPurgedWorkspaceWhenTheInstallationAccountIsRenamed() throws Exception {
        var event = resource("installation_target");
        var purged = purgedWorkspace(installationOf(event));

        handle(targets, ProviderEvents.event("github.?.?.installation_target", event));

        assertUnchanged(purged);
    }

    private Purged purgedWorkspace(long installationId) throws Exception {
        var created = workspaceWithInstallation(
                installationId, installationId, "purge-" + installationId, GitHubAccountType.ORGANIZATION, null);
        long id = Objects.requireNonNull(created.getId());
        long connection = WorkspaceTestFixtures.sourceId(id);
        purgeIdle(workspaceLifecycleService, created.getWorkspaceSlug());
        assertThat(row(id)).containsEntry("status", "PURGED");
        return new Purged(
                id, connection, installationId, row(id), workspacesOf(installationId, row(id).get("account_login")));
    }

    private void assertUnchanged(Purged purged) {
        assertThat(row(purged.id())).containsEntry("status", "PURGED").isEqualTo(purged.row());
        assertThat(workspacesOf(purged.installationId(), purged.row().get("account_login")))
                .isEqualTo(purged.workspaces());
    }

    private Map<String, @Nullable Object> row(long id) {
        var row = jdbc.queryForMap("SELECT * FROM workspace WHERE id = ?", id);
        // Two reads of one array are never equal, but their texts are.
        row.replaceAll((column, value) -> value instanceof Array array ? array.toString() : value);
        return row;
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

    private long installationOf(String event) {
        return objectMapper.readTree(event).at("/installation/id").asLong();
    }

    private static String resource(String name) throws Exception {
        return new ClassPathResource("integrations/github/" + name + ".json")
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private static long installationId(GitHubInstallationEventDTO event) {
        return Objects.requireNonNull(event.installation()).id();
    }

    private record Purged(
            long id, long connection, long installationId, Map<String, @Nullable Object> row, List<Long> workspaces) {}
}
