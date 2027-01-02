package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The item's number. Each read of its plan after {@link #lock} sees a state that no other step changes. */
@Transactional(readOnly = true)
public interface ItemNumberRepository extends Repository<ItemNumber, Long> {
    /** The item's number starts at zero with its first step. The caller has checked that the workspace has the item. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO item_news_head(item_id, workspace_id, n, revision)
            VALUES (:itemId, :workspaceId, 0, '')
            ON CONFLICT (item_id) DO NOTHING
            """)
    void start(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM ItemNumber h WHERE h.workspaceId = :workspaceId AND h.itemId = :itemId")
    Optional<ItemNumber> lock(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** Locks the numbers that these items already have, and returns the items that have one. */
    @NativeQuery("""
            SELECT h.item_id FROM item_news_head h
            WHERE h.workspace_id = :workspaceId AND h.item_id = ANY(CAST(:itemIds AS bigint[]))
            ORDER BY h.item_id FOR UPDATE
            """)
    List<Long> lockInIdOrder(@Param("workspaceId") long workspaceId, @Param("itemIds") Long[] itemIds);

    /** Without a lock, so it gives values: a loaded number would stay as it was read also after {@link #lock}. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemNumberRepository$Head(h.n, h.revision)
            FROM ItemNumber h WHERE h.workspaceId = :workspaceId AND h.itemId = :itemId
            """)
    Optional<Head> read(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    record Head(long n, String revision) {}

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM ItemNumber x WHERE x.workspaceId = :workspaceId")
    void deleteOf(@Param("workspaceId") long workspaceId);
}
