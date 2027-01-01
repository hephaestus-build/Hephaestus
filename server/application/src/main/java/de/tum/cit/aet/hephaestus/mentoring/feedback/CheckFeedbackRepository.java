package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface CheckFeedbackRepository extends Repository<Feedback, UUID> {
    @Query(value = """
        SELECT DISTINCT b.check_id AS checkId,f.id,f.destination,f.state,f.delivered_at AS deliveredAt,s.id AS responseId,s.resolution,s.usefulness,s.comment,s.admins_may_read AS adminsMayRead,s.created_at AS respondedAt
        FROM feedback f JOIN text_source b ON b.feedback_id=f.id AND b.workspace_id=f.workspace_id LEFT JOIN LATERAL (SELECT r.* FROM feedback_response r WHERE r.feedback_id=f.id AND r.workspace_id=f.workspace_id ORDER BY r.created_at DESC,r.id::text DESC LIMIT 1) s ON true
        WHERE f.workspace_id=:ws AND f.person_account_id=:developer AND b.check_id IN (:ids)
          AND\s""" + FeedbackDisplayEvidence.COMMUNICATED + """
        ORDER BY b.check_id,f.id
        """, nativeQuery = true)
    List<OwnFeedback> ownFeedback(long ws, long developer, Collection<UUID> ids);

    // A retracted copy is a note or summary edited to the withdrawal notice, or one that is gone, so it no longer
    // carries the feedback; only a posted copy is linked as the comment to read.
    @Query(value = """
        SELECT c.feedback_id AS feedbackId,c.id,c.kind,cp.external_url AS externalUrl,
               coalesce(cp.posted_at,c.chat_posted_at) AS postedAt
        FROM feedback_copy c
        LEFT JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
        WHERE c.workspace_id=:ws AND c.feedback_id IN (:ids)
          AND cp.seen IS DISTINCT FROM 'GONE' AND coalesce(cp.state,c.chat_state)='POSTED' AND coalesce(cp.posted_at,c.chat_posted_at) IS NOT NULL
        ORDER BY c.feedback_id,c.position,c.id
        """, nativeQuery = true)
    List<OwnCopy> ownCopies(long ws, Collection<UUID> ids);

    interface OwnFeedback {
        UUID getCheckId();

        UUID getId();

        FeedbackDestination getDestination();

        FeedbackState getState();

        @Nullable
        Instant getDeliveredAt();

        @Nullable
        UUID getResponseId();

        @Nullable
        FeedbackResolution getResolution();

        @Nullable
        FeedbackUsefulness getUsefulness();

        @Nullable
        String getComment();

        @Nullable
        Boolean getAdminsMayRead();

        @Nullable
        Instant getRespondedAt();
    }

    interface OwnCopy {
        UUID getFeedbackId();

        UUID getId();

        FeedbackCopyKind getKind();

        @Nullable
        String getExternalUrl();

        Instant getPostedAt();
    }

    record SummaryCopy(
            UUID feedbackId,
            UUID copyId,
            String body,
            Instant createdAt,
            @Nullable Instant postedAt) {}

    @Query(value = """
        SELECT f.id AS feedback_id,c.id AS copy_id,f.body,c.created_at,cp.posted_at
        FROM feedback f JOIN feedback_copy c ON c.workspace_id=f.workspace_id AND c.feedback_id=f.id
        JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=f.id
        WHERE f.workspace_id=:ws AND f.person_account_id=:developer AND f.review_id=:review AND f.item_id=:item
          AND f.destination='ON_WORK' AND c.kind='SUMMARY' AND c.removal_asked_at IS NULL
          AND c.stop_reason IS NULL AND cp.stop_reason IS NULL AND cp.readback IS NULL
          AND cp.wanted='PRESENT' AND cp.edited_ref IS NULL
          AND ((f.state='READY' AND cp.state='PLANNED' AND cp.seen='NOTHING' AND cp.posted_at IS NULL)
            OR (f.state='DELIVERED' AND cp.state='POSTED' AND cp.seen='PRESENT' AND cp.posted_at IS NOT NULL))
          AND length(f.body) BETWEEN 1 AND 8192
          AND (SELECT count(*) FROM text_source b WHERE b.workspace_id=f.workspace_id AND b.feedback_id=f.id) BETWEEN 1 AND 64
          AND EXISTS (SELECT 1 FROM text_source b WHERE b.workspace_id=f.workspace_id AND b.feedback_id=f.id
            AND b.check_id=:check AND\s""" + FeedbackDisplayEvidence.COMMUNICATED + """
          )
        ORDER BY c.created_at DESC,c.id LIMIT 1
        """, nativeQuery = true)
    Optional<SummaryCopy> summary(long ws, long developer, UUID review, long item, UUID check);
}
