package de.tum.cit.aet.hephaestus.mentoring.feedback.thread;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface FeedbackThreadResolutionRepository extends JpaRepository<FeedbackThreadResolution, UUID> {
    Optional<FeedbackThreadResolution> findByIdAndWorkspaceId(UUID id, long workspaceId);

    /** Whether any revision of the feedback that owns the thread is human-controlled. */
    @Query(value = """
        SELECT EXISTS (SELECT 1 FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id JOIN feedback f ON f.id = c.feedback_id
            AND f.workspace_id = c.workspace_id
          WHERE c.workspace_id = :workspaceId AND cp.thread_ref = :threadRef AND f.item_id = :itemId
            AND f.composition->>'humanControlled' = 'true')
        """, nativeQuery = true)
    boolean humanControlled(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("threadRef") String threadRef);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        SELECT r FROM FeedbackThreadResolution r
        WHERE r.workspaceId = :workspaceId AND r.itemId = :itemId AND r.threadRef = :threadRef
        """)
    Optional<FeedbackThreadResolution> lockThread(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("threadRef") String threadRef);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM FeedbackThreadResolution r WHERE r.id = :id AND r.workspaceId = :workspaceId")
    Optional<FeedbackThreadResolution> lockById(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Locate the current owner without loading the copy before the feedback lock. */
    @Query(value = """
        SELECT c.feedback_id FROM feedback_thread_resolution r
        JOIN feedback_copy c ON c.workspace_id=r.workspace_id AND c.id=r.copy_id
        WHERE r.workspace_id=:workspaceId AND r.id=:id
        """, nativeQuery = true)
    Optional<UUID> feedbackId(long workspaceId, UUID id);

    interface Location {
        long getItemId();

        String getThreadRef();
    }

    @Query(
            "select r.itemId as itemId,r.threadRef as threadRef from FeedbackThreadResolution r where r.workspaceId = :workspaceId and r.id = :id")
    Optional<Location> location(long workspaceId, UUID id);
}
