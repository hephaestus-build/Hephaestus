package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import static de.tum.cit.aet.hephaestus.context.connections.connection.DisconnectErasureCheck.WORDS;
import static de.tum.cit.aet.hephaestus.context.connections.connection.DisconnectErasureCheck.insert;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.DisconnectErasureCheck;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.AppInstallationCredential;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** What the admin reads before a GitHub or GitLab disconnect is what the disconnect does. */
class ScmDisconnectEffectsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final long INSTALLATION = 5_001L;

    @Autowired
    private DisconnectErasureCheck check;

    @Autowired
    private List<ConnectionStrategy> strategies;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private ConnectedRepositoryRepository connectedRepositories;

    @Autowired
    private ConnectedProjectRepository connectedProjects;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private long nextId = 880_301L;

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldEraseExactlyWhatItDeclaresWhenAnAdminDisconnectsTheSource(IntegrationKind kind) {
        boolean github = IntegrationKind.GITHUB.equals(kind);
        IdentityProvider provider = github ? ensureGitHubProvider() : ensureGitLabProvider();
        Workspace workspace = github
                ? WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(INSTALLATION, "acme"),
                        INSTALLATION)
                : WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace("acme"),
                        provider.getServerUrl());
        long workspaceId = workspace.getId();
        Connection connection = connections.findByWorkspaceId(workspaceId).getFirst();
        connection.setCredentials(
                github ? new AppInstallationCredential(INSTALLATION, "app") : new BearerToken("glpat-effects", null),
                credentials);
        connection = connections.saveAndFlush(connection);
        long person = Objects.requireNonNull(persistAccount("Source admin").getId());
        long contributor = nextId++;
        insert(
                "provider_user",
                Map.of(
                        "id",
                        contributor,
                        "server_id",
                        Objects.requireNonNull(provider.getId()),
                        "provider_user_key",
                        Long.toString(contributor),
                        "login",
                        "contributor",
                        "type",
                        "USER"));
        long own = github ? seedGitHub(workspace, provider, contributor) : seedGitLab(workspace, provider, contributor);
        String change = github ? "github.pull_request" : "gitlab.merge_request";
        check.seedReview(workspace, person, change, own, connection.getId());
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM item WHERE workspace_id = ? AND kind = ?", Long.class, workspaceId, change));
        long repository = Objects.requireNonNull(jdbc.queryForObject(
                github
                        ? "SELECT repository_id FROM github.pull_request WHERE id = ?"
                        : "SELECT project_id FROM gitlab.merge_request WHERE id = ?",
                Long.class,
                own));
        var chosen = StoredWorkFixtures.selectPlace(workspaceId, connection.getId(), repository);
        insert("review_scope_repository", Map.of("workspace_id", workspaceId, "item_id", chosen.itemId()));
        insert(
                "item_event",
                Map.of(
                        "workspace_id",
                        workspaceId,
                        "item_id",
                        item,
                        "name",
                        change + ".opened",
                        "found_by",
                        "SYNC",
                        "item_version",
                        "v1",
                        "evidence",
                        "{\"title\":\"" + WORDS + "\"}"));
        check.seedSync(workspaceId, Objects.requireNonNull(connection.getId()), kind);
        shareWorkWithAnotherWorkspace(workspace, provider, github);

        var tables = DisconnectErasureCheck.derivedTables();
        tables.putAll(github ? gitHubTables() : gitLabTables());
        // The activity history is told from the work itself, so it goes with the work.
        tables.put(Erased.ACTIVITY, Set.of(github ? "github.pull_request" : "gitlab.merge_request"));
        var kept = DisconnectErasureCheck.keptEverywhere();
        kept.put(Kept.OTHER_CHECKS, check.seedOtherReview(workspace, person, "slack.thread"));
        kept.put(
                Kept.SHARED_WORK,
                "SELECT count(*) FROM %s.issue WHERE title = 'Shared issue'".formatted(github ? "github" : "gitlab"));

        ConnectionStrategy strategy = strategies.stream()
                .filter(candidate -> candidate.kind().equals(kind))
                .findFirst()
                .orElseThrow();
        check.verify(connection, strategy, github, person, tables, kept);
    }

    private static final Set<String> GIT = Set.of(
            "git.repository",
            "git.commit",
            "git.actor",
            "git.commit_actor",
            "git.actor_account",
            "git.commit_file",
            "git.commit_parent",
            "git.account_question",
            "item_connection",
            "item_event");

    private static Map<Erased, Set<String>> gitHubTables() {
        return Map.of(
                Erased.WORK,
                with(
                        GIT,
                        "github.repository",
                        "github.label",
                        "github.milestone",
                        "github.issue",
                        "github.issue_label",
                        "github.issue_assignee",
                        "github.pull_request",
                        "github.pull_request_label",
                        "github.pull_request_assignee",
                        "github.pull_request_commit",
                        "github.commit",
                        "github.requested_reviewer",
                        "github.requested_team",
                        "github.comment",
                        "github.review",
                        "github.review_comment",
                        "github.review_thread",
                        "github.status_check_rollup_context",
                        "github.deleted_item"),
                Erased.REPOSITORIES,
                Set.of(
                        "github.connected_repository",
                        "github.repository_access",
                        "github.repository_collaborator",
                        "review_scope_repository"),
                Erased.TEAMS,
                Set.of(
                        "github.team",
                        "github.team_member",
                        "github.team_repository",
                        "github.organization_member",
                        "github.workspace_organization",
                        "github.workspace_team"));
    }

    private static Map<Erased, Set<String>> gitLabTables() {
        return Map.of(
                Erased.WORK,
                with(
                        GIT,
                        "gitlab.project",
                        "gitlab.label",
                        "gitlab.milestone",
                        "gitlab.issue",
                        "gitlab.issue_label",
                        "gitlab.issue_assignee",
                        "gitlab.merge_request",
                        "gitlab.merge_request_label",
                        "gitlab.pipeline_job",
                        "gitlab.pipeline_test_suite",
                        "gitlab.merge_request_assignee",
                        "gitlab.merge_request_commit",
                        "gitlab.reviewer",
                        "gitlab.approval",
                        "gitlab.discussion",
                        "gitlab.note",
                        "gitlab.deleted_item"),
                Erased.REPOSITORIES,
                Set.of(
                        "gitlab.connected_project",
                        "gitlab.project_access",
                        "gitlab.project_member",
                        "gitlab.item_retry",
                        "review_scope_repository"),
                Erased.TEAMS,
                Set.of(
                        "gitlab.\"group\"",
                        "gitlab.group_member",
                        "gitlab.workspace_group",
                        "gitlab.workspace_group_settings"));
    }

    private static Set<String> with(Set<String> common, String... own) {
        return Stream.concat(common.stream(), Stream.of(own)).collect(Collectors.toSet());
    }

    /** The first workspace reads the repository too: its disconnect must leave the other workspace's copy. */
    private void shareWorkWithAnotherWorkspace(Workspace workspace, IdentityProvider provider, boolean github) {
        // A workspace keeps a repository only while it has an active connection to its provider.
        Workspace other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("keeps-shared-work"));
        if (github) {
            WorkspaceTestFixtures.connectGitHubApp(connections, other, INSTALLATION + 1);
            long shared = gitHubRepository(provider, "acme/shared");
            row(
                    "github.issue",
                    provider,
                    "repository_id",
                    shared,
                    "number",
                    1,
                    "title",
                    "Shared issue",
                    "state",
                    "OPEN");
            for (Workspace reader : List.of(workspace, other)) connectRepository(reader, shared, "acme/shared");
        } else {
            WorkspaceTestFixtures.connectGitLab(connections, other, provider.getServerUrl());
            long shared = gitLabProject(provider, "acme/shared");
            row("gitlab.issue", provider, "project_id", shared, "iid", 1, "title", "Shared issue", "state", "opened");
            for (Workspace reader : List.of(workspace, other)) connectProject(reader, shared, "acme/shared");
        }
    }

    /** @return the pull request, which a review of this test names */
    private long seedGitHub(Workspace workspace, IdentityProvider provider, long contributor) {
        long id = gitHubRepository(provider, "acme/own");
        long connected = connectRepository(workspace, id, "acme/own");
        insert(
                "github.repository_collaborator",
                Map.of("repository_id", id, "user_id", contributor, "permission", "READ"));
        insert(
                "github.repository_access",
                Map.of(
                        "workspace_id",
                        workspace.getId(),
                        "connected_repository_id",
                        connected,
                        "server_id",
                        Objects.requireNonNull(provider.getId()),
                        "reader_native_id",
                        77L));
        long milestone = row(
                "github.milestone", provider, "repository_id", id, "number", 1, "state", "OPEN", "description", WORDS);
        long request = row(
                "github.pull_request",
                provider,
                "repository_id",
                id,
                "milestone_id",
                milestone,
                "number",
                1,
                "title",
                WORDS,
                "state",
                "OPEN");
        long issue = row(
                "github.issue",
                provider,
                "repository_id",
                id,
                "milestone_id",
                milestone,
                "number",
                2,
                "title",
                WORDS,
                "state",
                "OPEN");
        long label = row("github.label", provider, "repository_id", id);
        insert("github.pull_request_label", Map.of("pull_request_id", request, "label_id", label));
        jdbc.update("""
                UPDATE github.pull_request SET rollup_sha = repeat('a', 40), rollup_complete = FALSE,
                    rollup_observed_at = now(), rollup_awaiting_approval = FALSE WHERE id = ?
                """, request);
        insert(
                "github.status_check_rollup_context",
                Map.of(
                        "pull_request_id",
                        request,
                        "position",
                        0,
                        "kind",
                        "CheckRun",
                        "node_id",
                        "CR_1",
                        "name",
                        WORDS,
                        "status",
                        "queued"));
        insert("github.issue_label", Map.of("issue_id", issue, "label_id", label));
        insert("github.issue_assignee", Map.of("issue_id", issue, "user_id", contributor));
        row("github.comment", provider, "issue_id", issue, "author_id", contributor, "body", WORDS);
        insert("github.pull_request_assignee", Map.of("pull_request_id", request, "user_id", contributor));
        insert("github.deleted_item", Map.of("repository_id", id, "kind", "COMMENT", "native_id", nextId++));
        row("github.comment", provider, "pull_request_id", request, "author_id", contributor, "body", WORDS);
        long review = row(
                "github.review",
                provider,
                "pull_request_id",
                request,
                "author_id",
                contributor,
                "state",
                "APPROVED",
                "body",
                WORDS);
        long thread = row("github.review_thread", provider, "pull_request_id", request, "state", "UNRESOLVED");
        row(
                "github.review_comment",
                provider,
                "pull_request_id",
                request,
                "review_id",
                review,
                "thread_id",
                thread,
                "author_id",
                contributor,
                "body",
                WORDS);
        long commit = seedCommit(id, Objects.requireNonNull(provider.getId()), contributor);
        insert("github.commit", Map.of("commit_id", commit, "repository_id", id, "metadata_state", "COMPLETED"));

        long organization = row("github.organization", provider, "login", "acme");
        WorkspaceTestFixtures.linkOrganization(
                workspaces.findById(workspace.getId()).orElseThrow(), organization);
        insert(
                "github.organization_member",
                Map.of("organization_id", organization, "user_id", contributor, "role", "MEMBER"));
        long team = row("github.team", provider, "organization_id", organization, "name", "backend", "slug", "backend");
        insert("github.team_member", Map.of("team_id", team, "user_id", contributor, "role", "MEMBER"));
        insert("github.team_repository", Map.of("team_id", team, "repository_id", id, "permission", "READ"));
        return request;
    }

    /** @return the merge request, which a review of this test names */
    private long seedGitLab(Workspace workspace, IdentityProvider provider, long contributor) {
        long group = row(
                "gitlab.group",
                provider,
                "workspace_id",
                workspace.getId(),
                "connection_id",
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                "full_path",
                "acme");
        WorkspaceTestFixtures.linkGroup(workspaces.findById(workspace.getId()).orElseThrow(), group);
        insert("gitlab.group_member", Map.of("group_id", group, "user_id", contributor, "origin", "DIRECT"));
        insert(
                "gitlab.workspace_group_settings",
                Map.of("workspace_id", workspace.getId(), "group_id", group, "hidden", true));

        long id = gitLabProject(provider, "acme/own");
        long connected = connectProject(workspace, id, "acme/own");
        insert("gitlab.project_member", Map.of("project_id", id, "user_id", contributor, "origin", "DIRECT"));
        insert(
                "gitlab.project_access",
                Map.of(
                        "workspace_id",
                        workspace.getId(),
                        "connected_project_id",
                        connected,
                        "server_id",
                        Objects.requireNonNull(provider.getId()),
                        "reader_native_id",
                        77L));
        insert(
                "gitlab.item_retry",
                Map.of(
                        "workspace_id",
                        workspace.getId(),
                        "connected_project_id",
                        connected,
                        "kind",
                        "ISSUE",
                        "iid",
                        7));
        long request =
                row("gitlab.merge_request", provider, "project_id", id, "iid", 1, "title", WORDS, "state", "opened");
        row("gitlab.issue", provider, "project_id", id, "iid", 1, "title", WORDS, "state", "opened");
        long label = row("gitlab.label", provider, "project_id", id);
        insert("gitlab.merge_request_label", Map.of("merge_request_id", request, "label_id", label));
        jdbc.update("""
                UPDATE gitlab.merge_request SET head_pipeline_sha = repeat('a', 40), head_pipeline_status = 'failed',
                    head_pipeline_path = '/maps/-/pipelines/31', head_pipeline_complete = TRUE WHERE id = ?
                """, request);
        insert(
                "gitlab.pipeline_job",
                Map.of(
                        "merge_request_id",
                        request,
                        "position",
                        0,
                        "native_id",
                        101,
                        "name",
                        WORDS,
                        "status",
                        "FAILED"));
        insert(
                "gitlab.pipeline_test_suite",
                Map.of(
                        "merge_request_id",
                        request,
                        "position",
                        0,
                        "name",
                        WORDS,
                        "total",
                        1,
                        "passed",
                        0,
                        "failed",
                        1,
                        "skipped",
                        0,
                        "errors",
                        0));
        row("gitlab.milestone", provider, "project_id", id, "iid", 1, "state", "active", "description", WORDS);
        insert("gitlab.merge_request_assignee", Map.of("merge_request_id", request, "user_id", contributor));
        insert("gitlab.reviewer", Map.of("merge_request_id", request, "user_id", contributor, "state", "APPROVED"));
        insert("gitlab.approval", Map.of("merge_request_id", request, "user_id", contributor));
        insert("gitlab.deleted_item", Map.of("project_id", id, "kind", "NOTE", "native_id", nextId++));
        long discussion = nextId++;
        insert(
                "gitlab.discussion",
                Map.of(
                        "id",
                        discussion,
                        "server_id",
                        Objects.requireNonNull(provider.getId()),
                        "merge_request_id",
                        request,
                        "native_id",
                        "effects"));
        row(
                "gitlab.note",
                provider,
                "merge_request_id",
                request,
                "discussion_id",
                discussion,
                "author_id",
                contributor,
                "body",
                WORDS);
        seedCommit(id, Objects.requireNonNull(provider.getId()), contributor);
        return request;
    }

    private long seedCommit(long repository, long server, long author) {
        long commit = nextId++;
        insert(
                "git.commit",
                Map.of(
                        "id",
                        commit,
                        "repository_id",
                        repository,
                        "sha",
                        "0123456789abcdef0123456789abcdef01234567",
                        "message",
                        WORDS));
        insert("git.commit_parent", Map.of("commit_id", commit, "ordinal", 0, "sha", "a".repeat(40)));
        long actor = nextId++;
        insert(
                "git.actor",
                Map.of(
                        "id",
                        actor,
                        "repository_id",
                        repository,
                        "server_id",
                        server,
                        "name",
                        WORDS,
                        "email",
                        "author@example.test"));
        insert(
                "git.commit_actor",
                Map.of(
                        "actor_id",
                        actor,
                        "repository_id",
                        repository,
                        "commit_id",
                        commit,
                        "role",
                        "AUTHOR",
                        "ordinal",
                        0));
        insert(
                "git.actor_account",
                Map.of(
                        "actor_id",
                        actor,
                        "server_id",
                        server,
                        "user_id",
                        author,
                        "source",
                        "HOST",
                        "since",
                        Timestamp.from(Instant.now())));
        insert(
                "git.account_question",
                Map.of(
                        "actor_id",
                        actor,
                        "repository_id",
                        repository,
                        "commit_id",
                        commit,
                        "state",
                        "PENDING",
                        "attempts",
                        0));
        return commit;
    }

    private long gitHubRepository(IdentityProvider provider, String path) {
        return row("github.repository", provider, "name_with_owner", path, "visibility", "PRIVATE");
    }

    private long gitLabProject(IdentityProvider provider, String path) {
        return row("gitlab.project", provider, "path_with_namespace", path, "visibility", "PRIVATE");
    }

    private long connectRepository(Workspace workspace, long repository, String path) {
        return connectedRepositories
                .saveAndFlush(ConnectedRepositoryFixtures.connectedRepository(workspace, path, repository))
                .getId();
    }

    private long connectProject(Workspace workspace, long project, String path) {
        return connectedProjects
                .saveAndFlush(ConnectedProjectFixtures.connected(
                        workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), path, project))
                .getId();
    }

    /** Stores a row that the provider names by an id, which is the row's own id here. */
    private long row(String table, IdentityProvider provider, Object... columns) {
        long id = nextId++;
        var values = new HashMap<String, Object>();
        values.put("id", id);
        values.put("native_id", id);
        values.put("server_id", Objects.requireNonNull(provider.getId()));
        for (int column = 0; column < columns.length; column += 2) {
            values.put((String) columns[column], columns[column + 1]);
        }
        insert(table, values);
        return id;
    }
}
