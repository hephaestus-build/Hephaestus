package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Work of GitHub or GitLab as a sync stores it, in the tables of its tool. It is for a test that must hold for both
 * tools. A test of one tool stores that tool's entities.
 */
public final class StoredWorkFixtures {
    private StoredWorkFixtures() {}

    /** A repository of GitHub or a project of GitLab. */
    public record Place(boolean gitHub, long id, long serverId, long nativeId, String path, String url) {
        public String table() {
            return gitHub ? "github.repository" : "gitlab.project";
        }

        public ItemRef select(long workspaceId, long connectionId) {
            var kind = new ItemKind(gitHub ? ItemKind.GITHUB_REPOSITORY : ItemKind.GITLAB_PROJECT);
            return WorkFixtures.supply(workspaceId, connectionId, kind, Long.toString(nativeId), null);
        }

        public String connectedTable() {
            return gitHub ? "github.connected_repository" : "gitlab.connected_project";
        }

        String workUrl(boolean change, int number) {
            String route = gitHub ? (change ? "/pull/" : "/issues/") : (change ? "/-/merge_requests/" : "/-/issues/");
            return url + route + number;
        }
    }

    /** An issue, or with {@code change} a pull request or merge request. */
    public record Work(Place place, boolean change, long id, long nativeId, int number, String url) {
        public ItemRef select(long workspaceId, long connectionId) {
            var root = place.select(workspaceId, connectionId);
            var kind = new ItemKind(
                    place.gitHub()
                            ? (change ? ItemKind.GITHUB_PULL_REQUEST : ItemKind.GITHUB_ISSUE)
                            : (change ? ItemKind.GITLAB_MERGE_REQUEST : ItemKind.GITLAB_WORK_ITEM));
            return WorkFixtures.supply(workspaceId, connectionId, kind, Long.toString(nativeId), root.itemId());
        }

        public String table() {
            return workTable(place.gitHub(), change);
        }
    }

    public static ItemRef selectPlace(long workspace, long connection, long rowId) {
        var jdbc = WorkspaceTestFixtures.monitorJdbc();
        String tool = jdbc.queryForObject(
                "SELECT kind FROM connection WHERE workspace_id=? AND id=?", String.class, workspace, connection);
        var kind = new ItemKind(
                switch (Objects.requireNonNull(tool)) {
                    case "GITHUB" -> ItemKind.GITHUB_REPOSITORY;
                    case "GITLAB" -> ItemKind.GITLAB_PROJECT;
                    default -> throw new IllegalArgumentException(tool);
                });
        String nativeId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT m.native_id FROM " + kind.value() + " m WHERE m.id=?", String.class, rowId));
        return WorkFixtures.supply(workspace, connection, kind, nativeId, null);
    }

    /** Select a stored issue or change through the acting copy of its parent. */
    public static ItemRef selectWork(long workspace, long parent, long rowId) {
        return selectWork(workspace, acting(workspace, parent), parent, rowId);
    }

    public static ItemRef selectWork(long workspace, long connection, long parent, long rowId) {
        String table = workTable(WorkspaceTestFixtures.monitorJdbc(), rowId);
        return selectChild(
                workspace,
                connection,
                parent,
                rowId,
                table,
                new ItemKind(table.equals("gitlab.issue") ? ItemKind.GITLAB_WORK_ITEM : table));
    }

    public static ItemRef selectReview(long workspace, long parent, long rowId) {
        return selectChild(
                workspace,
                acting(workspace, parent),
                parent,
                rowId,
                "github.review",
                new ItemKind(ItemKind.GITHUB_PULL_REQUEST_REVIEW));
    }

    private static long acting(long workspace, long parent) {
        return WorkspaceTestFixtures.readInWorkspace(
                WorkspaceTestFixtures.monitorJdbc(),
                workspace,
                jdbc -> Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT public.acting_connection(workspace_id,id) FROM item WHERE workspace_id=? AND id=?",
                        Long.class,
                        workspace,
                        parent)));
    }

    private static ItemRef selectChild(
            long workspace, long connection, long parent, long rowId, String table, ItemKind kind) {
        var jdbc = WorkspaceTestFixtures.monitorJdbc();
        String nativeId = Objects.requireNonNull(
                jdbc.queryForObject("SELECT m.native_id FROM " + table + " m WHERE m.id=?", String.class, rowId));
        return WorkFixtures.supply(workspace, connection, kind, nativeId, parent);
    }

    public static long mirrorId(ItemRef item) {
        return mirrorId(WorkspaceTestFixtures.monitorJdbc(), item.workspaceId(), item.itemId());
    }

    public static String workTable(boolean gitHub, boolean change) {
        if (gitHub) return change ? "github.pull_request" : "github.issue";
        return change ? "gitlab.merge_request" : "gitlab.issue";
    }

    public static ItemRef selected(long workspace, long rowId) {
        var jdbc = WorkspaceTestFixtures.monitorJdbc();
        String table = workTable(jdbc, rowId);
        String owner = table.startsWith("github.") ? "repository_id" : "project_id";
        long repository = Objects.requireNonNull(
                jdbc.queryForObject("SELECT m." + owner + " FROM " + table + " m WHERE m.id=?", Long.class, rowId));
        var root = selectPlace(workspace, WorkspaceTestFixtures.sourceId(workspace), repository);
        return selectWork(workspace, root.itemId(), rowId);
    }

    public static void blocks(long workspace, long blocker, long blocked) {
        var source = selected(workspace, blocker);
        var target = selected(workspace, blocked);
        WorkspaceTestFixtures.inWorkspace(
                WorkspaceTestFixtures.monitorJdbc(),
                workspace,
                jdbc -> jdbc.update("""
                INSERT INTO item_relation(workspace_id,connection_id,from_item_id,kind,to_item_id,from_part,
                        from_place,version,to_part)
                VALUES (?,?,?,'blocks',?,'description','blocks','fixture','description')
                """, workspace, source.connectionId(), source.itemId(), target.itemId()));
    }

    public static List<Long> blockers(long workspace, long blocked) {
        var target = selected(workspace, blocked);
        var result = new ArrayList<Long>();
        var jdbc = WorkspaceTestFixtures.monitorJdbc();
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace,
                scoped -> result.addAll(
                        scoped.queryForList("""
                SELECT from_item_id FROM item_relation WHERE workspace_id=? AND connection_id=?
                    AND to_item_id=? AND kind='blocks'
                """, Long.class, workspace, target.connectionId(), target.itemId())));
        return result.stream().map(id -> mirrorId(jdbc, workspace, id)).sorted().toList();
    }

    public static void parent(long workspace, long childId, @Nullable Long parentId) {
        var child = selected(workspace, childId);
        var parent = parentId == null ? null : selected(workspace, parentId);
        WorkspaceTestFixtures.inWorkspace(WorkspaceTestFixtures.monitorJdbc(), workspace, jdbc -> {
            jdbc.update(
                    "DELETE FROM item_relation WHERE workspace_id=? AND connection_id=? AND from_item_id=? AND kind='parent'",
                    workspace,
                    child.connectionId(),
                    child.itemId());
            if (parent != null) {
                jdbc.update("""
                        INSERT INTO item_relation(workspace_id,connection_id,from_item_id,kind,to_item_id,from_part,
                                from_place,version,to_part)
                        VALUES (?,?,?,'parent',?,'description','parent','fixture','description')
                        """, workspace, child.connectionId(), child.itemId(), parent.itemId());
            }
        });
    }

    public static Optional<Long> parentId(long workspace, long childId) {
        var child = selected(workspace, childId);
        var parents = new ArrayList<Long>();
        WorkspaceTestFixtures.inWorkspace(
                WorkspaceTestFixtures.monitorJdbc(),
                workspace,
                jdbc -> parents.addAll(
                        jdbc.queryForList("""
                        SELECT to_item_id FROM item_relation
                        WHERE workspace_id=? AND connection_id=? AND from_item_id=? AND kind='parent'
                        """, Long.class, workspace, child.connectionId(), child.itemId())));
        return parents.stream().findFirst().map(id -> mirrorId(WorkspaceTestFixtures.monitorJdbc(), workspace, id));
    }

    /** One closing reference already observed through this connection. */
    public static void closes(long workspace, long changeId, long issueId) {
        var change = selected(workspace, changeId);
        var issue = selected(workspace, issueId);
        WorkspaceTestFixtures.inWorkspace(
                WorkspaceTestFixtures.monitorJdbc(),
                workspace,
                jdbc -> jdbc.update(
                        """
                INSERT INTO item_relation(workspace_id,connection_id,from_item_id,kind,to_item_id,from_part,
                        from_place,version,to_part)
                VALUES (?,?,?,'closes',?,'description',?,'fixture','description')
                """,
                        workspace,
                        change.connectionId(),
                        change.itemId(),
                        issue.itemId(),
                        change.kind().value().equals(ItemKind.GITHUB_PULL_REQUEST)
                                ? "closingIssuesReferences"
                                : "closesIssues"));
    }

    /** The table that holds the work with this id. One sequence gives the ids of all four tables. */
    public static String workTable(JdbcTemplate jdbc, long workId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT 'github.issue' FROM github.issue w WHERE w.id = ?
                UNION ALL SELECT 'github.pull_request' FROM github.pull_request w WHERE w.id = ?
                UNION ALL SELECT 'gitlab.issue' FROM gitlab.issue w WHERE w.id = ?
                UNION ALL SELECT 'gitlab.merge_request' FROM gitlab.merge_request w WHERE w.id = ?
                """, String.class, workId, workId, workId, workId));
    }

    /** The row to edit in tests that simulate a later provider update. */
    public static long mirrorId(JdbcTemplate jdbc, long workspaceId, long itemId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT w.id FROM item i JOIN (
                    SELECT 'github.issue' AS kind, server_id, native_id, id FROM github.issue
                    UNION ALL SELECT 'github.pull_request', server_id, native_id, id FROM github.pull_request
                    UNION ALL SELECT 'gitlab.work_item', server_id, native_id, id FROM gitlab.issue
                    UNION ALL SELECT 'gitlab.merge_request', server_id, native_id, id FROM gitlab.merge_request
                    UNION ALL SELECT 'github.pull_request_review', server_id, native_id, id FROM github.review
                ) w ON w.kind=i.kind AND w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id
                WHERE i.workspace_id=? AND i.id=?
                """, Long.class, workspaceId, itemId));
    }

    public static String workUrl(JdbcTemplate jdbc, long workId) {
        String table = workTable(jdbc, workId);
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT m." + (table.startsWith("github.") ? "html_url" : "web_url") + " FROM " + table
                        + " m WHERE m.id = ?",
                String.class,
                workId));
    }

    /** @param visibility {@code PUBLIC} or {@code PRIVATE} */
    public static Place place(
            JdbcTemplate jdbc, IdentityProvider provider, String path, long nativeId, String visibility) {
        boolean gitHub = provider.getType() == IdentityProviderType.GITHUB;
        long serverId = Objects.requireNonNull(provider.getId());
        String url = provider.getServerUrl() + "/" + path;
        String name = path.substring(path.lastIndexOf('/') + 1);
        long id = gitHub
                ? inserted(jdbc, """
                        INSERT INTO github.repository (server_id, native_id, name, name_with_owner, html_url,
                            default_branch, visibility, is_private, is_archived, is_disabled, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, 'main', ?, ?, false, false, now(), now()) RETURNING id
                        """, serverId, nativeId, name, path, url, visibility, !visibility.equals("PUBLIC"))
                : inserted(jdbc, """
                        INSERT INTO gitlab.project (server_id, native_id, name, path_with_namespace, web_url,
                            default_branch, visibility, archived, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, 'main', ?, false, now(), now()) RETURNING id
                        """, serverId, nativeId, name, path, url, visibility);
        return new Place(gitHub, id, serverId, nativeId, path, url);
    }

    /** The workspace takes the place through this connection. */
    public static void connectRepository(long workspaceId, Repository repository) {
        connect(
                WorkspaceTestFixtures.monitorJdbc(),
                workspaceId,
                WorkspaceTestFixtures.sourceId(workspaceId),
                new Place(
                        true,
                        repository.getId(),
                        repository.getServerId(),
                        repository.getNativeId(),
                        repository.getNameWithOwner(),
                        repository.getHtmlUrl()));
    }

    public static long connect(JdbcTemplate jdbc, long workspaceId, long connectionId, Place place) {
        WorkFixtures.registerServer(workspaceId, connectionId);
        return inserted(
                jdbc,
                "INSERT INTO " + place.connectedTable() + " (workspace_id, connection_id, server_id, native_id, "
                        + (place.gitHub() ? "name_with_owner" : "path_with_namespace")
                        + ", generated_paths) VALUES (?, ?, ?, ?, ?, '[]') RETURNING id",
                workspaceId,
                connectionId,
                place.serverId(),
                place.nativeId(),
                place.path());
    }

    /** Open work with a title and a description. A change has a base and a head commit. */
    public static Work work(
            JdbcTemplate jdbc, Place place, boolean change, int number, String title, @Nullable String body) {
        return work(jdbc, place, change, number, title, body, null, Instant.now());
    }

    /** As above, by an author who can be erased: the database then keeps neither the author nor the words. */
    public static Work work(
            JdbcTemplate jdbc,
            Place place,
            boolean change,
            int number,
            String title,
            @Nullable String body,
            @Nullable Long authorId,
            Instant at) {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        String url = place.workUrl(change, number);
        boolean gitHub = place.gitHub();
        var values = new LinkedHashMap<String, @Nullable Object>();
        values.put("server_id", place.serverId());
        values.put("native_id", nativeId);
        // GitHub gives each item a node ID, and a bound reader finds only items that have one.
        if (gitHub) values.put("node_id", (change ? "PR_" : "I_") + nativeId);
        values.put(gitHub ? "repository_id" : "project_id", place.id());
        values.put(gitHub ? "number" : "iid", number);
        values.put("title", title);
        values.put(gitHub ? "body" : "description", body);
        values.put(gitHub ? "html_url" : "web_url", url);
        values.put("author_id", authorId);
        values.put("created_at", Timestamp.from(at));
        values.put("updated_at", Timestamp.from(at));
        values.put("state", gitHub ? "OPEN" : "opened");
        if (change) {
            values.put("base_sha", "a".repeat(40));
            values.put("head_sha", "b".repeat(40));
            values.put(gitHub ? "base_ref_name" : "target_branch", "main");
            values.put(gitHub ? "head_ref_name" : "source_branch", "topic");
            values.put("draft", false);
            if (gitHub) values.put("merged", false);
            for (String size : new String[] {"additions", "deletions", "changed_files", "commits"}) values.put(size, 0);
        }
        String table = workTable(gitHub, change);
        long id = inserted(
                jdbc,
                "INSERT INTO " + table + " (" + String.join(", ", values.keySet()) + ") VALUES (?"
                        + ", ?".repeat(values.size() - 1) + ") RETURNING id",
                values.values().toArray());
        return new Work(place, change, id, nativeId, number, url);
    }

    /** A message on the work itself, on no line of a change. Returns the id that the tool gave it. */
    public static long message(JdbcTemplate jdbc, Work work, @Nullable Long authorId, String body, Instant createdAt) {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        boolean gitHub = work.place().gitHub();
        String owner = !work.change() ? "issue_id" : gitHub ? "pull_request_id" : "merge_request_id";
        jdbc.update(
                "INSERT INTO " + (gitHub ? "github.comment" : "gitlab.note") + " (server_id, native_id, " + owner
                        + ", author_id, body, " + (gitHub ? "html_url" : "web_url")
                        + ", created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                work.place().serverId(),
                nativeId,
                work.id(),
                authorId,
                body,
                work.url() + "#message-" + nativeId,
                Timestamp.from(createdAt),
                Timestamp.from(createdAt));
        return nativeId;
    }

    /** Changes columns of the stored work, named as its table names them. */
    public static void change(JdbcTemplate jdbc, Work work, Map<String, ? extends @Nullable Object> values) {
        var arguments = new ArrayList<@Nullable Object>(values.values());
        arguments.add(work.id());
        jdbc.update(
                "UPDATE " + work.table() + " SET " + String.join(" = ?, ", values.keySet()) + " = ? WHERE id = ?",
                arguments.toArray());
    }

    private static long inserted(JdbcTemplate jdbc, String sql, @Nullable Object... values) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, values));
    }
}
