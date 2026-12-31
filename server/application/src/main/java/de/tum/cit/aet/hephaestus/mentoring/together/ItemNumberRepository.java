package de.tum.cit.aet.hephaestus.mentoring.together;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The item's number. Each read of its plan after {@link #lock} sees a state that no other step changes. */
interface ItemNumberRepository extends Repository<ItemNumber, Long> {
    /** The item's number starts at zero with its first step. An item of another workspace gets no row. */
    @Modifying
    @NativeQuery("""
            INSERT INTO item_news_head(item_id, workspace_id, n, revision)
            SELECT i.id, i.workspace_id, 0, '' FROM item i WHERE i.id = :itemId AND i.workspace_id = :workspaceId
            ON CONFLICT (item_id) DO NOTHING
            """)
    void start(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM ItemNumber h WHERE h.workspaceId = :workspaceId AND h.itemId = :itemId")
    Optional<ItemNumber> lock(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    @Query("SELECT h FROM ItemNumber h WHERE h.workspaceId = :workspaceId AND h.itemId = :itemId")
    Optional<ItemNumber> find(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    @Modifying
    @Query("DELETE FROM ItemNumber x WHERE x.workspaceId = :workspaceId")
    void deleteOf(@Param("workspaceId") long workspaceId);
}
