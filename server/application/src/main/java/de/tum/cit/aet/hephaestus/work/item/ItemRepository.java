package de.tum.cit.aet.hephaestus.work.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ItemRepository extends JpaRepository<Item, Long> {
    Optional<Item> findByIdAndWorkspaceId(long itemId, long workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Item i WHERE i.workspaceId = :workspaceId AND i.id = :itemId")
    Optional<Item> lockByIdAndWorkspaceId(@Param("itemId") long itemId, @Param("workspaceId") long workspaceId);

    /** For the removal of a workspace. One statement, because an item can be the parent of another. */
    @Modifying
    @Query("DELETE FROM Item i WHERE i.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    List<Item> findByWorkspaceIdAndIdIn(long workspaceId, List<Long> ids);

    /** The path of each of the workspace's items among {@code ids}, in one read however many there are. */
    @Query(
            value = "SELECT id, COALESCE(path, '') AS path FROM item WHERE workspace_id = :workspaceId"
                    + " AND id = ANY(CAST(:ids AS bigint[]))",
            nativeQuery = true)
    List<ItemPath> paths(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids);

    interface ItemPath {
        long getId();

        String getPath();
    }

    @Query(value = """
            SELECT i.* FROM item i WHERE i.workspace_id=:workspaceId AND i.kind=:kind AND i.source_id=:sourceId
            AND ((i.kind NOT LIKE 'scm.%' AND i.kind<>'docs.document' AND i.connection_id IS NULL)
                 OR (i.kind LIKE 'scm.%' AND EXISTS (
                     SELECT FROM workspace_source_provider s WHERE s.workspace_id=i.workspace_id AND s.connection_id=i.connection_id)))
            LIMIT 2
            """, nativeQuery = true)
    List<Item> findSource(
            @Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("sourceId") long sourceId);

    @Query(value = """
            SELECT * FROM item WHERE workspace_id=:workspaceId AND kind=:kind AND source_id=:sourceId
              AND connection_id IS NOT DISTINCT FROM CAST(:connectionId AS bigint)
            """, nativeQuery = true)
    Optional<Item> findOnConnection(long workspaceId, String kind, long sourceId, @Nullable Long connectionId);

    @NativeQuery("""
            SELECT id FROM item WHERE workspace_id=:workspaceId AND connection_id=:connectionId
              AND source_tool=:tool ORDER BY id
            """)
    List<Long> importedIds(long workspaceId, long connectionId, String tool);

    @NativeQuery("""
            SELECT id FROM item WHERE workspace_id=:workspaceId AND connection_id=:connectionId
              AND source_tool=:tool AND kind=:kind AND source_id=ANY(CAST(:ids AS bigint[])) ORDER BY id
            """)
    List<Long> importedIds(long workspaceId, long connectionId, String tool, String kind, Long[] ids);

    /** Each item of the workspace that kept this native ID, removed or not. A source that came back has a new item. */
    @Query(
            value = "SELECT id FROM item WHERE workspace_id = :workspaceId AND kind = :kind"
                    + " AND source_provider_id = :providerId AND source_native_id = :nativeId",
            nativeQuery = true)
    List<Long> findIdsByNativeId(
            @Param("workspaceId") long workspaceId,
            @Param("kind") String kind,
            @Param("providerId") long providerId,
            @Param("nativeId") long nativeId);

    @Modifying
    @Query("UPDATE Item i SET i.sourceProviderId = :providerId, i.sourceNativeId = :nativeId"
            + " WHERE i.workspaceId = :workspaceId AND i.id = :itemId AND i.sourceNativeId IS NULL")
    int keepNativeId(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("providerId") long providerId,
            @Param("nativeId") long nativeId);

    /**
     * The workspace's items of {@code kinds} whose source id is among {@code sourceIds}, in one read. Each connection
     * that imported a source has its own row, including after removal.
     */
    @Query(
            value =
                    "SELECT id AS \"id\", kind AS \"kind\", source_id AS \"sourceId\", connection_id AS \"connectionId\" FROM item"
                            + " WHERE workspace_id = :workspaceId AND kind IN (:kinds) AND source_id=ANY(CAST(:sourceIds AS bigint[]))",
            nativeQuery = true)
    List<SourceItem> findSources(
            @Param("workspaceId") long workspaceId,
            @Param("kinds") Collection<String> kinds,
            @Param("sourceIds") Long[] sourceIds);

    interface SourceItem {
        @Nullable
        Long getConnectionId();

        long getId();

        String getKind();

        long getSourceId();
    }

    Optional<Item> findByWorkspaceIdAndParentIdAndPath(long workspaceId, long parentId, String path);

    @WorkspaceAgnostic(
            "Instance-wide repository exclusion finds the workspaces that hold its work; each withdraws under its own lock")
    @Query(value = """
            WITH RECURSIVE tree(workspace_id, id, removed_at) AS (
              SELECT s.workspace_id, s.id, s.removed_at FROM item s
              WHERE s.kind = :kind AND s.source_id = ANY(CAST(:sourceIds AS bigint[]))
              UNION ALL
              SELECT c.workspace_id, c.id, c.removed_at FROM item c
              JOIN tree t ON c.workspace_id = t.workspace_id AND c.parent_id = t.id
            )
            SELECT DISTINCT workspace_id FROM tree WHERE removed_at IS NULL
            """, nativeQuery = true)
    List<Long> findWorkspaceIdsHoldingSources(@Param("kind") String kind, @Param("sourceIds") Long[] sourceIds);

    @WorkspaceAgnostic(
            "A person's erasure finds the workspaces of the person's sources; their source ids bound the read")
    @Query(
            value = "SELECT DISTINCT workspace_id FROM item WHERE kind IN (:kinds)"
                    + " AND source_id = ANY(CAST(:sourceIds AS bigint[]))"
                    + " AND (kind<>'docs.document' OR id = ANY(CAST(:documentItems AS bigint[])))",
            nativeQuery = true)
    List<Long> findWorkspaceIdsWithSources(
            @Param("kinds") Collection<String> kinds,
            @Param("sourceIds") Long[] sourceIds,
            @Param("documentItems") Long[] documentItems);

    @Modifying
    @Query(value = """
            INSERT INTO item(workspace_id, connection_id, source_tool, kind, source_id, parent_id, path, created_at)
            VALUES (:#{#registration.workspaceId()}, :connectionId, :sourceTool, :#{#registration.kind().value()},
                    :#{#registration.sourceId()}, :#{#registration.parentId()}, :#{#registration.path()}, :at)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            ItemRegistration registration, @Nullable Long connectionId, @Nullable String sourceTool, Instant at);

    /** Every child of one item, removed or not: a removed item can still have live items below it. */
    List<Item> findByWorkspaceIdAndParentId(long workspaceId, long parentId);

    /** Ends the item and unlists it with everything under it, after each {@link #refresh} that runs. */
    @NativeQuery("SELECT item_end(:workspaceId, :itemId, CAST(:at AS timestamptz))")
    boolean remove(long workspaceId, long itemId, Instant at);

    /** Revives an import only on the connection that owns it, and lists it again. Legacy orphans have no connection. */
    @NativeQuery("SELECT item_restore(:workspaceId, :itemId)")
    boolean restore(long workspaceId, long itemId);

    /** Lists the item as its tool stores it now, or unlists it. */
    @NativeQuery("""
            SELECT count(item_refresh(ARRAY(SELECT i.id FROM item i WHERE i.workspace_id = :workspaceId AND i.id = :itemId)))
            """)
    long refresh(long workspaceId, long itemId);

    @WorkspaceAgnostic("One stored source has an item in each workspace that imports it, and each shows the same words")
    @NativeQuery("""
            SELECT count(item_refresh(ARRAY(SELECT i.id FROM item i WHERE i.kind = :kind
              AND i.source_id = ANY(CAST(:sourceIds AS bigint[])) AND i.removed_at IS NULL)))
            """)
    long refreshSources(String kind, Long[] sourceIds);
}
