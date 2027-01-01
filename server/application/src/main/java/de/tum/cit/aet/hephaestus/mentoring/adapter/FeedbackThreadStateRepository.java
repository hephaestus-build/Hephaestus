package de.tum.cit.aet.hephaestus.mentoring.adapter;

import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface FeedbackThreadStateRepository extends Repository<Feedback, UUID> {
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query(value = """
        UPDATE feedback f SET composition=jsonb_set(f.composition,'{humanControlled}','true'::jsonb)
        WHERE f.workspace_id=:workspaceId AND EXISTS(SELECT 1 FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
          WHERE c.workspace_id=f.workspace_id AND c.feedback_id=f.id AND f.item_id=:itemId AND cp.thread_ref=:threadRef)
        """, nativeQuery = true)
    int protect(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("threadRef") String threadRef);

    @Query(value = """
        SELECT f.id FROM feedback f
        WHERE f.workspace_id=:workspaceId AND EXISTS(SELECT 1 FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
          WHERE c.workspace_id=f.workspace_id AND c.feedback_id=f.id AND f.item_id=:itemId AND cp.thread_ref=:threadRef)
        ORDER BY f.id FOR UPDATE
        """, nativeQuery = true)
    List<UUID> hold(long workspaceId, long itemId, String threadRef);
}
