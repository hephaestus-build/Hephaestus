package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Teams, groups, repositories and work in GitHub's and GitLab's own tables, for tests of reads that both tools answer.
 * Each method returns the stored id.
 */
public final class ToolRows {
    private static final AtomicLong NATIVE_IDS = new AtomicLong(610_000_000);

    private final JdbcTemplate jdbc;

    public ToolRows(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** An organization that the workspace connected through {@code connection}. */
    public long gitHubOrganization(long workspace, long connection, long provider, String login) {
        long id = insert(
                "INSERT INTO github.organization (server_id, native_id, login) VALUES (?, ?, ?) RETURNING id",
                provider,
                nativeId(),
                login);
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace,
                bound -> bound.update(
                        "INSERT INTO github.workspace_organization (workspace_id, connection_id, organization_id) VALUES (?, ?, ?)",
                        workspace,
                        connection,
                        id));
        return id;
    }

    /** @param privacy {@code VISIBLE} or {@code SECRET} */
    public long gitHubTeam(long organization, @Nullable Long parent, String name, String privacy) {
        return insert("""
                INSERT INTO github.team (server_id, native_id, organization_id, parent_id, name, slug, privacy)
                SELECT server_id, ?, id, ?, ?, ?, ? FROM github.organization WHERE id = ? RETURNING id
                """, nativeId(), parent, name, name, privacy, organization);
    }

    public void gitHubMember(long team, ProviderUser user) {
        jdbc.update(
                "INSERT INTO github.team_member (team_id, user_id, role) VALUES (?, ?, 'MEMBER')", team, user.getId());
    }

    public void gitHubHolds(long team, long repository) {
        jdbc.update(
                "INSERT INTO github.team_repository (team_id, repository_id, permission) VALUES (?, ?, 'WRITE')",
                team,
                repository);
    }

    public void gitHubAsks(long pullRequest, long team) {
        jdbc.update("INSERT INTO github.requested_team (pull_request_id, team_id) VALUES (?, ?)", pullRequest, team);
    }

    public void gitHubHides(long workspace, long team, boolean hidden) {
        WorkspaceTestFixtures.inWorkspace(jdbc, workspace, bound -> bound.update("""
                INSERT INTO github.workspace_team (workspace_id, team_id, hidden) VALUES (?, ?, ?)
                ON CONFLICT (workspace_id, team_id) DO UPDATE SET hidden = excluded.hidden
                """, workspace, team, hidden));
    }

    /** A private repository. */
    public long gitHubRepository(long provider, String path) {
        return insert("""
                INSERT INTO github.repository (native_id, server_id, name, name_with_owner, html_url, visibility,
                    default_branch, is_archived, is_disabled, is_private)
                VALUES (?, ?, ?, ?, ?, 'PRIVATE', 'main', false, false, true) RETURNING id
                """, nativeId(), provider, last(path), path, "https://github.com/" + path);
    }

    public long gitHubPullRequest(long repository, int number, String title, ProviderUser author, String at) {
        return insert("""
                INSERT INTO github.pull_request (server_id, repository_id, number, native_id, title, html_url, state,
                    draft, merged, author_id, created_at, updated_at)
                SELECT server_id, id, ?, ?, ?, html_url || '/pull/' || ?, 'OPEN', false, false, ?,
                    CAST(? AS timestamptz), CAST(? AS timestamptz)
                FROM github.repository WHERE id = ? RETURNING id
                """, number, nativeId(), title, number, author.getId(), at, at, repository);
    }

    /** A group; one without a parent is the group that the workspace connected through {@code connection}. */
    public long gitLabRootGroup(long workspace, long connection, long provider, String path) {
        long id = gitLabGroup(workspace, connection, provider, null, path);
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace,
                bound -> bound.update(
                        "INSERT INTO gitlab.workspace_group (group_id, workspace_id, connection_id) VALUES (?, ?, ?)",
                        id,
                        workspace,
                        connection));
        return id;
    }

    public long gitLabGroup(long workspace, long connection, long provider, @Nullable Long parent, String path) {
        return gitLabGroup(workspace, connection, provider, parent, path, nativeId());
    }

    public long gitLabGroup(
            long workspace, long connection, long provider, @Nullable Long parent, String path, long nativeId) {
        return OrganizationJobs.workspace(workspace)
                .call(() -> insert(
                        """
                INSERT INTO gitlab."group" (workspace_id, connection_id, server_id, native_id, parent_group_id, full_path, name, web_url)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                """,
                        workspace,
                        connection,
                        provider,
                        nativeId,
                        parent,
                        path,
                        last(path),
                        "https://gitlab.com/" + path));
    }

    /**
     * @param origin {@code DIRECT}, {@code INHERITED}, {@code INVITED} or {@code UNKNOWN}
     * @param from the stored group that gives the membership; null if GitLab did not say it
     */
    public void gitLabMember(
            long workspace, long group, ProviderUser user, String level, String origin, @Nullable Long from) {
        OrganizationJobs.workspace(workspace).run(() -> jdbc.update("""
                INSERT INTO gitlab.group_member (group_id, user_id, origin, access_level, from_group_native_id)
                VALUES (?, ?, ?, ?, (SELECT native_id FROM gitlab."group" WHERE id = ?))
                """, group, user.getId(), origin, level, from));
    }

    public void gitLabHides(long workspace, long group, boolean hidden) {
        WorkspaceTestFixtures.inWorkspace(jdbc, workspace, bound -> bound.update("""
                INSERT INTO gitlab.workspace_group_settings (workspace_id, group_id, hidden) VALUES (?, ?, ?)
                ON CONFLICT (workspace_id, group_id) DO UPDATE SET hidden = excluded.hidden
                """, workspace, group, hidden));
    }

    /** A private project whose features only its members can open. */
    public long gitLabProject(long provider, long group, String path) {
        return insert("""
                INSERT INTO gitlab.project (native_id, server_id, group_id, name, path_with_namespace, web_url,
                    visibility, default_branch, archived, issues_access, merge_requests_access, repository_access,
                    feature_access_read_at)
                VALUES (?, ?, ?, ?, ?, ?, 'PRIVATE', 'main', false, 'PRIVATE', 'PRIVATE', 'PRIVATE',
                    now() - interval '1 minute')
                RETURNING id
                """, nativeId(), provider, group, last(path), path, "https://gitlab.com/" + path);
    }

    public long gitLabMergeRequest(long project, int iid, String title, ProviderUser author, String at) {
        return insert("""
                INSERT INTO gitlab.merge_request (server_id, project_id, iid, native_id, title, web_url, state, draft,
                    author_id, created_at, updated_at)
                SELECT server_id, id, ?, ?, ?, web_url || '/-/merge_requests/' || ?, 'opened', false, ?,
                    CAST(? AS timestamptz), CAST(? AS timestamptz)
                FROM gitlab.project WHERE id = ? RETURNING id
                """, iid, nativeId(), title, iid, author.getId(), at, at, project);
    }

    public long gitLabIssue(long project, int iid, ProviderUser author, boolean confidential) {
        return insert("""
                INSERT INTO gitlab.issue (server_id, project_id, iid, native_id, title, state, confidential, author_id,
                    created_at, updated_at)
                SELECT server_id, id, ?, ?, ?, 'opened', ?, ?, now(), now() FROM gitlab.project WHERE id = ?
                RETURNING id
                """, iid, nativeId(), "Issue " + iid, confidential, author.getId(), project);
    }

    /** The workspace takes the repository or project through {@code connection}, and the tool named its readers. */
    public void connect(Tool tool, long workspace, long connection, long repository, ProviderUser... readers) {
        long connected =
                insert("""
                INSERT INTO %1$s (workspace_id, connection_id, server_id, native_id, %2$s, visibility_class,
                    proof_state, proof_reason, readers_synced_at, proof_connection_id, proof_access_generation,
                    generated_paths)
                SELECT s.workspace_id, s.connection_id, r.server_id, r.native_id, r.%2$s, 'RESTRICTED', 'PROVEN',
                    'READERS_LISTED', statement_timestamp(), s.connection_id, s.repository_access_generation,
                    CAST('[]' AS jsonb)
                FROM %3$s r JOIN active_connection s ON s.server_id = r.server_id
                WHERE r.id = ? AND s.workspace_id = ? AND s.connection_id = ? RETURNING id
                """.formatted(tool.connected, tool.path, tool.repository), repository, workspace, connection);
        WorkspaceTestFixtures.inWorkspace(jdbc, workspace, bound -> {
            for (var reader : readers)
                bound.update(
                        "INSERT INTO %s (workspace_id, %s, server_id, reader_native_id) VALUES (?, ?, ?, ?)"
                                .formatted(tool.access, tool.key),
                        workspace,
                        connected,
                        reader.getServerId(),
                        reader.getNativeId());
        });
    }

    /** The tool no longer names {@code reader} to {@code connection}. */
    public void lose(Tool tool, long workspace, long connection, long repository, ProviderUser reader) {
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace,
                bound -> bound.update(
                        """
                DELETE FROM %1$s WHERE reader_native_id = ? AND %2$s = (SELECT c.id FROM %3$s c JOIN %4$s r
                    ON r.server_id = c.server_id AND r.native_id = c.native_id
                    WHERE c.workspace_id = ? AND c.connection_id = ? AND r.id = ?)
                """.formatted(tool.access, tool.key, tool.connected, tool.repository),
                        reader.getNativeId(),
                        workspace,
                        connection,
                        repository));
    }

    /** The tool named the stored readers again to {@code connection}, with the access that it has now. */
    public void listAgain(Tool tool, long workspace, long connection, long repository) {
        assertThat(jdbc.update(
                        """
                UPDATE %1$s SET proof_state = 'PROVEN', proof_reason = 'READERS_LISTED',
                    readers_synced_at = statement_timestamp(), %2$s
                WHERE workspace_id = ? AND connection_id = ?
                    AND (server_id, native_id) = (SELECT server_id, native_id FROM %3$s WHERE id = ?)
                """.formatted(
                                        tool.connected,
                                        WorkspaceTestFixtures.withCurrentAccess(tool.connected),
                                        tool.repository),
                        workspace,
                        connection,
                        repository))
                .isOne();
    }

    /** The tables with who can open a repository. */
    public enum Tool {
        GITHUB(
                "github.repository",
                "github.connected_repository",
                "name_with_owner",
                "github.repository_access",
                "connected_repository_id"),
        GITLAB(
                "gitlab.project",
                "gitlab.connected_project",
                "path_with_namespace",
                "gitlab.project_access",
                "connected_project_id");

        private final String repository;
        private final String connected;
        private final String path;
        private final String access;
        private final String key;

        Tool(String repository, String connected, String path, String access, String key) {
            this.repository = repository;
            this.connected = connected;
            this.path = path;
            this.access = access;
            this.key = key;
        }
    }

    private long insert(String sql, @Nullable Object... values) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, values));
    }

    private static long nativeId() {
        return NATIVE_IDS.incrementAndGet();
    }

    private static String last(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
