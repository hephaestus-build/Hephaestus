package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Where the items of source control stand in the index of a workspace. What they say is in the rows of their tool. */
@Transactional(readOnly = true)
public interface ScmItemQueryRepository extends Repository<Item, Long>, ItemOrigins {
    String PLACES = """
            (SELECT id,server_id,native_id,'github.repository' AS kind,name_with_owner AS path FROM github.repository
             UNION ALL SELECT id,server_id,native_id,'gitlab.project',path_with_namespace FROM gitlab.project)
            """;

    /**
     * PostgreSQL uses an index of each table for a join on this union only if each branch reads one table, has no
     * {@code WHERE} and gives each column the same type. So a caller filters outside.
     */
    String WORK = """
            (SELECT id,server_id,native_id,'github.issue' AS kind,repository_id FROM github.issue
             UNION ALL SELECT id,server_id,native_id,'github.pull_request',repository_id FROM github.pull_request
             UNION ALL SELECT id,server_id,native_id,'gitlab.work_item',project_id FROM gitlab.issue
             UNION ALL SELECT id,server_id,native_id,'gitlab.merge_request',project_id FROM gitlab.merge_request
             UNION ALL SELECT v.id,v.server_id,v.native_id,'github.pull_request_review',
                  (SELECT p.repository_id FROM github.pull_request p WHERE p.id=v.pull_request_id) FROM github.review v)
            """;

    String ROOT_ITEMS = """
            FROM item root JOIN\s""" + PLACES + """
             place ON place.server_id=root.server_id AND place.kind=root.kind
                AND place.native_id=root.native_number
            """;

    String ROOTS = ROOT_ITEMS + """
            JOIN item_connection c ON c.workspace_id=root.workspace_id AND c.item_id=root.id
            """;

    @NativeQuery(
            "SELECT EXISTS (SELECT 1 " + ROOTS + " WHERE root.workspace_id=:workspaceId AND place.id=:repositoryId)")
    boolean holdsRepository(long workspaceId, long repositoryId);

    @WorkspaceAgnostic("Removals in different workspaces must lock the same provider repository")
    @NativeQuery(
            "SELECT count(pg_advisory_xact_lock(hashtextextended('repository-removal:' || CAST(:repositoryId AS text), 0)))")
    long lockForRemoval(long repositoryId);

    @WorkspaceAgnostic("An orphan can only be deleted after all workspace selections end")
    // A removal can see only its own connections. The last withdrawal marks the workspace's item removed.
    @NativeQuery("SELECT DISTINCT root.workspace_id " + ROOT_ITEMS + """
            WHERE place.id=ANY(CAST(:ids AS bigint[])) AND root.removed_at IS NULL
            """)
    List<Long> workspaces(Long[] ids);

    record Selection(long workspaceId, long connectionId, long itemId, String kind) {
        public ItemRef item() {
            return new ItemRef(workspaceId, itemId, new ItemKind(kind), connectionId);
        }

        public WorkspaceConnectionRef source() {
            return new WorkspaceConnectionRef(
                    IntegrationKind.fromName(Objects.requireNonNull(item().sourceTool())),
                    workspaceId,
                    null,
                    connectionId);
        }
    }

    @NativeQuery("SELECT root.workspace_id,c.connection_id,root.id,root.kind " + ROOTS + """
            WHERE root.workspace_id=:workspaceId AND place.id=ANY(CAST(:ids AS bigint[]))
              AND (CAST(:connectionId AS bigint) IS NULL OR c.connection_id=:connectionId)
            ORDER BY c.connection_id,root.id
            """)
    List<Selection> roots(long workspaceId, @Nullable Long connectionId, Long[] ids);

    @NativeQuery("""
            SELECT i.workspace_id,c.connection_id,i.id,i.kind FROM item i
            JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
            WHERE i.workspace_id=:workspaceId AND i.server_id=:server AND i.native_id=CAST(:nativeId AS text)
              AND i.kind IN ('github.repository','gitlab.project')
              AND (CAST(:connectionId AS bigint) IS NULL OR c.connection_id=:connectionId)
            ORDER BY c.connection_id,i.id
            """)
    List<Selection> rootsOnServer(long workspaceId, @Nullable Long connectionId, long server, long nativeId);

    @Override
    @Nullable
    @Query(value = """
        SELECT i.kind, i.source_tool AS tool FROM item i
        WHERE i.workspace_id=:workspaceId AND i.id=:itemId
        """, nativeQuery = true)
    Origin origin(long workspaceId, long itemId);

    /** An item, the pull request that holds it if it is a review, and its repository. */
    interface Node {
        long getId();

        long getWorkspaceId();

        String getKind();

        long getRowId();

        /** Null for an item that no connection brought. */
        @Nullable
        String getTool();

        boolean getRemoved();

        @Nullable
        Long getConnectionId();

        /** The provider that the connection reads, while it is active. */
        @Nullable
        Long getConnectedServerId();

        @Nullable
        String getHolderKind();

        @Nullable
        Long getHolderRowId();

        /** Also true without a holder. */
        boolean getHolderRemoved();

        @Nullable
        Long getParentId();

        long getRootId();

        long getRepositoryId();

        boolean getRootRemoved();
    }

    // A native ID may remain under a stale repository name. Follow this copy to its repository,
    // through the pull request for a review, before matching a stored row.
    String IMPORTS = """
        FROM item i
        JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
        LEFT JOIN item_connection h ON i.kind='github.pull_request_review' AND h.workspace_id=c.workspace_id
            AND h.connection_id=c.connection_id AND h.item_id=c.parent_item_id
        JOIN item root ON root.workspace_id=i.workspace_id AND root.server_id=i.server_id
            AND root.id=coalesce(h.parent_item_id,c.parent_item_id,i.id)
        JOIN\s""" + PLACES + """
         place ON place.server_id=root.server_id AND place.kind=root.kind AND place.native_id=root.native_number
        """;

    String WORK_ROW = WORK + """
         w ON w.kind=i.kind AND w.server_id=i.server_id AND w.native_id=i.native_number
            AND w.repository_id=place.id
        """;

    String NODES = """
        SELECT i.id,i.workspace_id,i.kind,coalesce(w.id,place.id) AS row_id,i.source_tool AS tool,
            i.removed_at IS NOT NULL AS removed,c.connection_id,active.server_id AS connected_server_id,
            holder.kind AS holder_kind,pr.id AS holder_row_id,holder.id IS NULL OR holder.removed_at IS NOT NULL AS holder_removed,
            c.parent_item_id AS parent_id,root.id AS root_id,place.id AS repository_id,root.removed_at IS NOT NULL AS root_removed
        """ + IMPORTS + """
        LEFT JOIN active_connection active ON active.workspace_id=c.workspace_id
            AND active.connection_id=c.connection_id AND active.server_id=i.server_id
        LEFT JOIN item holder ON i.kind='github.pull_request_review' AND holder.workspace_id=c.workspace_id
            AND holder.id=c.parent_item_id AND holder.kind='github.pull_request'
        LEFT JOIN github.pull_request pr ON pr.server_id=holder.server_id AND pr.native_id=holder.native_number
            AND pr.repository_id=place.id
        LEFT JOIN\s""" + WORK_ROW;

    String SELECTED = """
        JOIN root_actor actor ON actor.acting AND actor.workspace_id=root.workspace_id AND actor.item_id=root.id
          AND actor.connection_id=c.connection_id AND (w.id IS NOT NULL OR i.id=root.id)
        """;

    @NativeQuery(NODES + SELECTED + " WHERE i.workspace_id=:workspaceId AND i.id IN (:ids)")
    List<Node> nodes(long workspaceId, List<Long> ids);

    // Bound the parent walk to candidates. A native ID can also name a stale copy after a repository rename,
    // so WORK_ROW must still match the requested row in the repository reached through this connection.
    @NativeQuery(NODES + SELECTED + """
            WHERE i.workspace_id=:workspaceId AND i.id=ANY(ARRAY(
                SELECT candidate.id FROM\s""" + WORK + """
                 wanted JOIN item candidate ON candidate.kind=wanted.kind AND candidate.server_id=wanted.server_id
                    AND candidate.native_number=wanted.native_id
                WHERE candidate.workspace_id=:workspaceId AND wanted.id=ANY(CAST(:ids AS bigint[]))))
              AND w.id=ANY(CAST(:ids AS bigint[]))
            """)
    List<Node> ofWork(long workspaceId, Long[] ids);

    String WORK_ITEMS = IMPORTS + " JOIN " + WORK_ROW;

    record ImportedItem(long workspaceId, long itemId) {}

    // A bound transaction sees only its own item_connection rows. The item identities belong to the organization.
    @WorkspaceAgnostic("Address a confirmed deletion to the other workspaces before the shared row goes away")
    @NativeQuery("SELECT i.workspace_id,i.id FROM item i JOIN " + WORK + """
             w ON w.kind=i.kind AND w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id
            WHERE w.id=:id AND i.kind IN (:kinds) AND i.removed_at IS NULL
              AND i.workspace_id<>public.current_owner_workspace()
            ORDER BY i.workspace_id,i.id
            """)
    List<ImportedItem> otherImports(List<String> kinds, long id);

    @NativeQuery("""
            SELECT i.workspace_id,c.connection_id,i.id,i.kind FROM item i
            JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
            WHERE i.workspace_id=:workspaceId AND i.id=:itemId
              AND NOT EXISTS (SELECT FROM\s""" + WORK + """
                 w WHERE w.kind=i.kind AND w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id)
            ORDER BY c.connection_id
            """)
    List<Selection> missing(long workspaceId, long itemId);

    @WorkspaceAgnostic("A deletion or erasure applies to all selections of the affected provider rows")
    @NativeQuery("SELECT i.workspace_id,c.connection_id,i.id,i.kind " + WORK_ITEMS + """
            WHERE w.id=ANY(CAST(:ids AS bigint[])) AND i.kind IN (:kinds)
            ORDER BY i.workspace_id,c.connection_id,i.id
            """)
    List<Selection> selected(List<String> kinds, Long[] ids);

    @NativeQuery("SELECT i.workspace_id,c.connection_id,i.id,i.kind " + WORK_ITEMS + """
            WHERE i.workspace_id=:workspaceId AND c.connection_id=:connectionId AND w.id=:id
            AND i.kind IN (:kinds)
            """)
    Optional<Selection> work(long workspaceId, long connectionId, List<String> kinds, long id);

    @NativeQuery("SELECT w.id " + WORK_ITEMS + """
            JOIN active_connection active ON active.workspace_id=c.workspace_id
                AND active.connection_id=c.connection_id AND active.server_id=i.server_id
            WHERE i.workspace_id=:workspaceId AND c.connection_id=:connectionId AND i.id=:itemId AND i.kind=:kind
            """)
    Optional<Long> workRow(long workspaceId, long connectionId, long itemId, String kind);

    @NativeQuery("SELECT place.id " + ROOTS + """
            JOIN active_connection active ON active.workspace_id=c.workspace_id
                AND active.connection_id=c.connection_id AND active.server_id=root.server_id
            WHERE root.workspace_id=:workspaceId AND c.connection_id=:connectionId AND root.id=:itemId
            """)
    Optional<Long> repositoryRow(long workspaceId, long connectionId, long itemId);

    @NativeQuery("SELECT DISTINCT w.id " + WORK_ITEMS + """
            WHERE i.workspace_id=:workspaceId AND i.kind=:kind AND w.id=ANY(CAST(:ids AS bigint[]))
            """)
    Set<Long> held(long workspaceId, String kind, Long[] ids);

    record NativeWork(
            long id,
            String kind,
            String nativeId,
            @Nullable String url,
            @Nullable Instant updated,
            @Nullable String title,
            @Nullable String body) {}

    String DESCRIPTIONS = """
            (SELECT id,repository_id,server_id,native_id,'github.issue' AS kind,html_url AS url,updated_at,title,body FROM github.issue WHERE deleted_at IS NULL
                UNION ALL SELECT id,repository_id,server_id,native_id,'github.pull_request',html_url,updated_at,title,body FROM github.pull_request WHERE deleted_at IS NULL
                UNION ALL SELECT id,project_id,server_id,native_id,'gitlab.work_item',web_url,updated_at,title,description FROM gitlab.issue WHERE deleted_at IS NULL AND NOT confidential
                UNION ALL SELECT id,project_id,server_id,native_id,'gitlab.merge_request',web_url,updated_at,title,description FROM gitlab.merge_request WHERE deleted_at IS NULL
            """;

    record ClosingLink(long itemId, long sourceId, @Nullable Long peerId) {}

    @NativeQuery("SELECT DISTINCT i.id,w.id,linked.peer " + WORK_ITEMS + """
            JOIN item_actor actor ON actor.workspace_id=i.workspace_id AND actor.item_id=i.id
                AND actor.connection_id=c.connection_id AND actor.acting
            LEFT JOIN LATERAL (
                SELECT peer.id AS peer FROM item_relation r
                JOIN item peer ON peer.workspace_id=r.workspace_id AND peer.removed_at IS NULL
                    AND peer.id=CASE WHEN r.from_item_id=i.id THEN r.to_item_id ELSE r.from_item_id END
                JOIN item_actor other_actor ON other_actor.workspace_id=peer.workspace_id AND other_actor.item_id=peer.id
                    AND other_actor.connection_id=r.connection_id AND other_actor.acting
                WHERE r.workspace_id=i.workspace_id AND r.connection_id=c.connection_id AND r.kind='closes'
                    AND (r.from_item_id=i.id OR r.to_item_id=i.id)
            ) linked ON true
            WHERE i.workspace_id=:workspaceId
                AND i.removed_at IS NULL AND w.id IN (:ids)
            ORDER BY i.id, w.id, linked.peer DESC
            """)
    List<ClosingLink> closingLinks(long workspaceId, List<Long> ids);

    record Related(long id, long repositoryId) {}

    @NativeQuery("SELECT p.id,p.repository_id " + WORK_ITEMS + """
            JOIN item_relation r ON r.workspace_id=i.workspace_id AND r.connection_id=c.connection_id
                AND r.from_item_id=i.id AND r.kind='parent'
            JOIN item parent ON parent.workspace_id=r.workspace_id AND parent.id=r.to_item_id
                AND parent.removed_at IS NULL AND parent.server_id=i.server_id AND parent.kind=i.kind
            JOIN item_connection pc ON pc.workspace_id=parent.workspace_id AND pc.item_id=parent.id
                AND pc.connection_id=c.connection_id
            JOIN\s""" + WORK + """
             p ON p.kind=parent.kind AND p.server_id=parent.server_id AND p.native_id=parent.native_number
            WHERE i.workspace_id=:workspaceId AND c.connection_id=:connectionId AND w.id=:issueId
            """)
    Optional<Related> parentIssue(long workspaceId, long connectionId, long issueId);

    @NativeQuery("SELECT source.id,source.repository_id " + WORK_ITEMS + """
            JOIN item_relation r ON r.workspace_id=i.workspace_id AND r.connection_id=c.connection_id
                AND r.to_item_id=i.id AND r.kind='closes'
            JOIN item change ON change.workspace_id=r.workspace_id AND change.id=r.from_item_id
            JOIN\s""" + WORK + """
             source ON source.kind=change.kind AND source.server_id=change.server_id
                AND source.native_id=change.native_number
            WHERE i.workspace_id=:workspaceId AND c.connection_id=:connectionId AND w.id=:issueId
            ORDER BY source.repository_id,source.id
            """)
    List<Related> closingChanges(long workspaceId, long connectionId, long issueId);

    String SELECTED_WORK = """
            SELECT w.id,w.kind,CAST(w.native_id AS text),w.url,w.updated_at,w.title,w.body
            """ + ROOTS + """
            JOIN\s""";
    String UNDER_ROOT = """
             w ON w.repository_id=place.id AND w.server_id=place.server_id
            WHERE root.workspace_id=:workspaceId AND c.connection_id=:connectionId AND root.id=:rootId
              AND w.native_id IS NOT NULL
            """;

    @NativeQuery(SELECTED_WORK + DESCRIPTIONS + """
                UNION ALL SELECT v.id,p.repository_id,v.server_id,v.native_id,'github.pull_request_review',NULL,NULL,NULL,NULL
                  FROM github.review v JOIN github.pull_request p ON p.id=v.pull_request_id)
            """ + UNDER_ROOT + " AND w.id=:id AND w.kind IN (:kinds)")
    Optional<NativeWork> nativeWork(long workspaceId, long connectionId, long rootId, long id, List<String> kinds);

    @NativeQuery(SELECTED_WORK + DESCRIPTIONS + ")" + UNDER_ROOT + """
            AND (w.kind,w.id) > (:afterKind,:afterId)
            ORDER BY w.kind,w.id LIMIT :batch
            """)
    List<NativeWork> live(long workspaceId, long connectionId, long rootId, String afterKind, long afterId, int batch);

    record Child(long itemId, long rowId) {}

    @NativeQuery("SELECT i.id,w.id " + WORK_ITEMS + """
            WHERE i.workspace_id=:workspaceId AND c.connection_id=:connectionId AND c.parent_item_id=:parentId
              AND i.kind=:kind AND w.id=ANY(CAST(:ids AS bigint[]))
            """)
    List<Child> children(long workspaceId, long connectionId, long parentId, String kind, Long[] ids);

    record RootReader(long repositoryId, long connectionId) {}

    @NativeQuery(
            "SELECT place.id,c.connection_id " + ROOTS + " WHERE root.workspace_id=:workspaceId AND root.id=:itemId")
    List<RootReader> rootReaders(long workspaceId, long itemId);

    record Reader(long itemId, long connectionId, @Nullable Long parentId, long rootId) {}

    @NativeQuery("""
        SELECT c.item_id,c.connection_id,c.parent_item_id,coalesce(parent.parent_item_id,c.parent_item_id,c.item_id)
        FROM item_connection c
        LEFT JOIN item_connection parent ON parent.workspace_id=c.workspace_id
          AND parent.connection_id=c.connection_id AND parent.item_id=c.parent_item_id
        WHERE c.workspace_id=:workspaceId AND c.item_id IN (:ids) ORDER BY c.item_id,c.connection_id
        """)
    List<Reader> readers(long workspaceId, List<Long> ids);

    @NativeQuery(NODES + SELECTED + " WHERE i.workspace_id=:workspaceId AND root.id=i.id ORDER BY i.id")
    List<Node> repositories(long workspaceId);
}
