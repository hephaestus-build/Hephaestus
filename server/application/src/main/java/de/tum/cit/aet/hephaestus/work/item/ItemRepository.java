package de.tum.cit.aet.hephaestus.work.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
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
    /** An item in a native query. "SELECT i.*" lacks the connection and its state: they are no columns of the table. */
    String ITEM = """
            SELECT i.*, (SELECT own.connection_id FROM item_source own WHERE own.item_id=i.id) AS "connectionId",
                EXISTS (SELECT 1 FROM item_source own JOIN workspace_source_provider active
                    ON active.connection_id=own.connection_id WHERE own.item_id=i.id) AS "connected"
            FROM item i
            """;

    Optional<Item> findByIdAndWorkspaceId(long itemId, long workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Item i WHERE i.workspaceId = :workspaceId AND i.id = :itemId")
    Optional<Item> lockByIdAndWorkspaceId(@Param("itemId") long itemId, @Param("workspaceId") long workspaceId);

    /** For the removal of a workspace. One statement, because an item can be the parent of another. */
    @Modifying
    @Query("DELETE FROM Item i WHERE i.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    List<Item> findByWorkspaceIdAndIdIn(long workspaceId, List<Long> ids);

    @Query(value = ITEM + """
            WHERE i.workspace_id=:workspaceId AND i.kind=:kind AND i.source_id=:sourceId
            AND ((i.kind NOT LIKE 'scm.%' AND i.kind<>'docs.document' AND i.source_tool IS NULL)
                 OR (i.kind LIKE 'scm.%' AND EXISTS (
                     SELECT FROM item_source own JOIN workspace_source_provider s ON s.connection_id=own.connection_id
                     WHERE own.item_id=i.id AND s.workspace_id=i.workspace_id)))
            LIMIT 2
            """, nativeQuery = true)
    List<Item> findSource(
            @Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("sourceId") long sourceId);

    /** The item of this source in its tool, or of this submission. Imports that an upgrade retired have no tool. */
    @NativeQuery(ITEM + """
            WHERE i.workspace_id=:workspaceId AND i.kind=:kind AND i.source_id=:sourceId
              AND i.source_tool IS NOT DISTINCT FROM CAST(:tool AS text)
            """)
    Optional<Item> findBySource(long workspaceId, String kind, long sourceId, @Nullable String tool);

    /** The item of this source if the connection reads it or did so before it ended. */
    @NativeQuery(ITEM + """
            WHERE i.workspace_id=:workspaceId AND i.kind=:kind AND i.source_id=:sourceId
              AND i.source_tool IS NOT NULL
              AND EXISTS (SELECT FROM item_reader r WHERE r.item_id=i.id AND r.connection_id=:connectionId)
            """)
    Optional<Item> findOnConnection(long workspaceId, String kind, long sourceId, long connectionId);

    /** A retained import keeps its reader for history after the connection stops monitoring the repository. */
    @NativeQuery("""
            SELECT EXISTS (
                SELECT FROM item i
                JOIN item_reader r ON r.item_id = i.id AND r.workspace_id = i.workspace_id
                JOIN item_actor a ON a.workspace_id = i.workspace_id AND a.connection_id = r.connection_id
                    AND a.source_id = i.source_id
                JOIN workspace_source_provider active ON active.workspace_id = a.workspace_id
                    AND active.connection_id = a.connection_id
                WHERE i.workspace_id = :workspaceId AND i.id = :itemId AND r.ended_at IS NULL)
            """)
    boolean isMonitored(long workspaceId, long itemId);

    /** Work that another connection reads now is not only of this one, so it is not here. */
    String IMPORTED = """
            WITH RECURSIVE imported AS (
              SELECT c.item_id AS id FROM item_connection c
              WHERE c.workspace_id=:workspaceId AND c.connection_id=:connectionId AND c.source_tool=:tool
                AND NOT EXISTS (SELECT FROM item_connection other WHERE other.item_id=c.item_id
                    AND other.workspace_id=:workspaceId AND other.connection_id<>c.connection_id AND other.ended_at IS NULL)
              UNION ALL
              SELECT i.id FROM imported up JOIN item i ON i.workspace_id=:workspaceId AND i.parent_id=up.id
            )
            """;

    /** The work that only this connection brought, also work that ended. */
    @NativeQuery(IMPORTED + "SELECT id FROM imported ORDER BY id")
    List<Long> importedIds(long workspaceId, long connectionId, String tool);

    @NativeQuery(IMPORTED + """
            SELECT i.id FROM imported JOIN item i ON i.workspace_id=:workspaceId AND i.id=imported.id
            WHERE i.kind=:kind AND i.source_id=ANY(CAST(:ids AS bigint[])) ORDER BY i.id
            """)
    List<Long> importedIds(long workspaceId, long connectionId, String tool, String kind, Long[] ids);

    /** When the first of these items was stored. No session read any of them before. */
    @NativeQuery("SELECT MIN(created_at) FROM item WHERE workspace_id=:workspaceId AND id=ANY(CAST(:ids AS bigint[]))")
    Instant firstStored(long workspaceId, Long[] ids);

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
     * The workspace's items of {@code kinds} whose source id is among {@code sourceIds}, in one read. An item has a row
     * for each connection that reads it or did so before, and one row if no connection ever did.
     */
    @NativeQuery("""
            SELECT i.id, i.kind, i.source_id, r.connection_id FROM item i LEFT JOIN item_reader r ON r.item_id=i.id
            WHERE i.workspace_id=:workspaceId AND i.kind IN (:kinds) AND i.source_id=ANY(CAST(:sourceIds AS bigint[]))
            """)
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

    boolean existsByWorkspaceIdAndKindAndSourceIdAndRemovedAtIsNull(long workspaceId, ItemKind kind, long sourceId);

    @WorkspaceAgnostic("A stored source outlives one workspace while another workspace still indexes it")
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM item i WHERE i.kind = :kind AND i.source_id = :sourceId"
                    + " AND i.removed_at IS NULL)",
            nativeQuery = true)
    boolean isIndexed(@Param("kind") String kind, @Param("sourceId") long sourceId);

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
            INSERT INTO item(workspace_id, source_tool, kind, source_id, parent_id, created_at)
            VALUES (:#{#registration.workspaceId()}, :sourceTool, :#{#registration.kind().value()},
                    :#{#registration.sourceId()}, :#{#registration.parentId()}, :at)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(ItemRegistration registration, @Nullable String sourceTool, Instant at);

    /** Every child of one item, removed or not: a removed item can still have live items below it. */
    List<Item> findByWorkspaceIdAndParentId(long workspaceId, long parentId);

    /** Ends the item and unlists it with everything under it, after each {@link #refresh} that runs. */
    @NativeQuery("SELECT item_end(:workspaceId, :itemId, CAST(:at AS timestamptz))")
    boolean remove(long workspaceId, long itemId, Instant at);

    /**
     * The connection reads this import, from now on or again. An ended import comes back with the work under it.
     *
     * @return whether the connection did not read it before
     */
    @NativeQuery("SELECT item_connect(:workspaceId, :itemId, :connectionId)")
    boolean connect(long workspaceId, long itemId, long connectionId);

    /**
     * The connection reads this import no more. The import ends with the last connection that reads it.
     *
     * @return whether the connection read it before
     */
    @NativeQuery("SELECT item_disconnect(:workspaceId, :itemId, :connectionId, CAST(:at AS timestamptz))")
    boolean disconnect(long workspaceId, long itemId, long connectionId, Instant at);

    /** Brings ended work back and lists it again. Work of a tool comes back only under an import that is connected. */
    @NativeQuery("SELECT item_restore(:workspaceId, :itemId)")
    boolean restore(long workspaceId, long itemId);

    /** Lists the item as its tool stores it now, or unlists it. */
    @NativeQuery("""
            SELECT count(item_refresh(ARRAY(SELECT i.id FROM item i WHERE i.workspace_id = :workspaceId AND i.id = :itemId)))
            """)
    long refresh(long workspaceId, long itemId);
}
