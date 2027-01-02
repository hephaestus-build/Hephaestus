package de.tum.cit.aet.hephaestus.context.entities.items.item;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ItemRepository extends JpaRepository<Item, Long> {
    Optional<Item> findByIdAndWorkspaceId(long itemId, long workspaceId);

    @NativeQuery("SELECT kind FROM item WHERE workspace_id=:workspaceId AND id=:itemId")
    Optional<String> kind(long workspaceId, long itemId);

    @Transactional(propagation = Propagation.MANDATORY)
    @NativeQuery("SELECT kind FROM item WHERE workspace_id=:workspaceId AND id=:itemId FOR UPDATE")
    Optional<String> lockKind(long workspaceId, long itemId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Item i WHERE i.workspaceId = :workspaceId AND i.id = :itemId")
    Optional<Item> lockByIdAndWorkspaceId(@Param("itemId") long itemId, @Param("workspaceId") long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM Item i WHERE i.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(@Param("workspaceId") long workspaceId);

    record Selection(long id, String kind, @Nullable Long connection, boolean removed) {}

    @NativeQuery("""
            SELECT i.id,i.kind,a.connection_id,i.removed_at IS NOT NULL
            FROM item i LEFT JOIN item_actor a ON a.workspace_id=i.workspace_id AND a.item_id=i.id AND a.acting
            WHERE i.workspace_id=:workspaceId AND i.id=ANY(CAST(:ids AS bigint[]))
            """)
    List<Selection> selected(long workspaceId, Long[] ids);

    record Submission(long id, long submissionId) {}

    @NativeQuery("""
            SELECT id, submission_id FROM item
            WHERE workspace_id=:workspaceId AND id=ANY(CAST(:ids AS bigint[])) AND submission_id IS NOT NULL
            """)
    List<Submission> submissions(long workspaceId, Long[] ids);

    Optional<Item> findByWorkspaceIdAndKindAndSubmissionId(long workspaceId, ItemKind kind, long submissionId);

    @NativeQuery("""
            SELECT id FROM item WHERE workspace_id=:workspaceId AND server_id=:serverId
            AND source_tool=:tool AND kind=:kind AND native_id=:nativeId
            """)
    Optional<Long> nativeItem(long workspaceId, long serverId, String tool, String kind, String nativeId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO item(workspace_id,kind,submission_id,created_at)
            VALUES (:workspaceId,:kind,:submissionId,statement_timestamp())
            ON CONFLICT (workspace_id,kind,submission_id) DO NOTHING
            """)
    void submit(long workspaceId, String kind, long submissionId);

    @NativeQuery("""
            SELECT DISTINCT c.item_id FROM item_connection c
            WHERE c.workspace_id=:workspaceId AND c.connection_id=:connectionId AND c.source_tool=:tool
              AND NOT EXISTS (SELECT FROM item_connection other
                  WHERE other.workspace_id=:workspaceId AND other.item_id=c.item_id
                    AND other.connection_id<>c.connection_id)
            ORDER BY c.item_id
            """)
    List<Long> importedIds(long workspaceId, long connectionId, String tool);

    @NativeQuery("""
            SELECT DISTINCT item_id FROM item_connection
            WHERE workspace_id=:workspaceId AND parent_item_id=:parentId ORDER BY item_id
            """)
    List<Long> childIds(long workspaceId, long parentId);

    @NativeQuery("""
            SELECT parent_item_id FROM item_connection
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND item_id=:itemId
            """)
    Optional<Long> parent(long workspaceId, long connectionId, long itemId);

    @NativeQuery("SELECT MIN(created_at) FROM item WHERE workspace_id=:workspaceId AND id=ANY(CAST(:ids AS bigint[]))")
    Instant firstStored(long workspaceId, Long[] ids);
}
