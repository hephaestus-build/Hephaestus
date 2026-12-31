package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.item.Item;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Where the items of source control stand in the index of a workspace. What they say is in the rows of their tool. */
public interface ScmItemQueryRepository extends Repository<Item, Long>, ItemOrigins {
    /** Whether the workspace holds the repository as an active item, also one that it no longer connects. */
    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM item i WHERE i.workspace_id=:workspaceId AND i.kind='scm.repository'
          AND i.parent_id IS NULL AND i.source_id=:repositoryId AND i.removed_at IS NULL)
        """, nativeQuery = true)
    boolean holdsRepository(long workspaceId, long repositoryId);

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

        long getSourceId();

        /** Null for an item that no connection brought. */
        @Nullable
        String getTool();

        boolean getRemoved();

        @Nullable
        Long getConnectionId();

        /** The provider that the connection reads, while it is active. */
        @Nullable
        Long getConnectedProviderId();

        @Nullable
        String getHolderKind();

        @Nullable
        Long getHolderSourceId();

        /** Also true without a holder. */
        boolean getHolderRemoved();

        long getRootId();

        long getRootSourceId();

        boolean getRootRemoved();
    }

    String NODES = """
        SELECT i.id, i.workspace_id, i.kind, i.source_id, i.source_tool AS tool, i.removed_at IS NOT NULL AS removed,
            own.connection_id, own.provider_id AS connected_provider_id,
            holder.kind AS holder_kind, holder.source_id AS holder_source_id,
            holder.id IS NULL OR holder.removed_at IS NOT NULL AS holder_removed,
            root.id AS root_id, root.source_id AS root_source_id, root.removed_at IS NOT NULL AS root_removed
        FROM item i
        LEFT JOIN LATERAL (SELECT s.connection_id, active.provider_id FROM item_source s
            LEFT JOIN workspace_source_provider active ON active.workspace_id=s.workspace_id
                AND active.connection_id=s.connection_id
            WHERE s.item_id=i.id LIMIT 1) own ON true
        LEFT JOIN item holder ON i.kind='scm.pull_request_review' AND holder.workspace_id=i.workspace_id
            AND holder.id=i.parent_id AND holder.source_tool IS NOT DISTINCT FROM i.source_tool
        JOIN item root ON root.workspace_id=i.workspace_id AND root.kind='scm.repository' AND root.parent_id IS NULL
            AND root.source_tool IS NOT DISTINCT FROM i.source_tool
            AND root.id=CASE i.kind WHEN 'scm.repository' THEN i.id
                WHEN 'scm.pull_request_review' THEN holder.parent_id ELSE i.parent_id END
        """;

    /** An item without a repository above it is absent. */
    @NativeQuery(NODES + " WHERE i.workspace_id=:workspaceId AND i.id IN (:ids)")
    List<Node> nodes(long workspaceId, List<Long> ids);

    /** The live items of these issues and pull requests. */
    @NativeQuery(NODES + """
         WHERE i.workspace_id=:workspaceId AND i.source_id=ANY(CAST(:sourceIds AS bigint[]))
            AND i.kind IN ('scm.issue','scm.pull_request') AND i.removed_at IS NULL
        ORDER BY i.id
        """)
    List<Node> ofWork(long workspaceId, Long[] sourceIds);

    @WorkspaceAgnostic("One stored issue has an item in each workspace that reads it, and a comment on it has no other")
    @NativeQuery(NODES + " WHERE i.source_id=:sourceId AND i.kind IN ('scm.issue','scm.pull_request')"
            + " ORDER BY i.workspace_id, i.id")
    List<Node> inEachWorkspace(long sourceId);

    record Indexed(long workspaceId, long itemId) {}

    @WorkspaceAgnostic("A tool deleted one stored row, which has an item in each workspace that reads it")
    @NativeQuery("SELECT i.workspace_id, i.id FROM item i WHERE i.kind=:kind AND i.source_id=:sourceId")
    List<Indexed> indexed(String kind, long sourceId);

    record Reader(long itemId, long connectionId) {}

    /** Each connection that reads these items now. */
    @NativeQuery("""
        SELECT r.item_id, r.connection_id FROM item_reader r
        WHERE r.workspace_id=:workspaceId AND r.item_id IN (:ids) AND r.ended_at IS NULL
        ORDER BY r.item_id, r.connection_id
        """)
    List<Reader> readers(long workspaceId, List<Long> ids);

    /** The source ids of the live items of one kind right below an item. */
    @NativeQuery("""
        SELECT i.source_id FROM item i
        WHERE i.workspace_id=:workspaceId AND i.parent_id=:parentId AND i.kind=:kind AND i.removed_at IS NULL
        """)
    List<Long> sourcesBelow(long workspaceId, long parentId, String kind);

    /** The live repository items of a workspace. */
    @NativeQuery(NODES + """
         WHERE i.workspace_id=:workspaceId AND i.kind='scm.repository' AND i.removed_at IS NULL
        ORDER BY i.id
        """)
    List<Node> repositories(long workspaceId);
}
