package de.tum.cit.aet.hephaestus.mentor.practices.feedback;

import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface ResultFeedbackRepository extends Repository<Feedback, UUID> {
    @Query(value = """
        SELECT DISTINCT b.result_id AS resultId,f.id,f.destination,f.state,f.delivered_at AS deliveredAt,s.resolution,s.usefulness,s.comment,s.created_at AS respondedAt
        FROM feedback f JOIN feedback_basis b ON b.feedback_id=f.id AND b.workspace_id=f.workspace_id LEFT JOIN LATERAL (SELECT r.* FROM feedback_response r WHERE r.feedback_id=f.id AND r.workspace_id=f.workspace_id ORDER BY r.created_at DESC,r.id::text DESC LIMIT 1) s ON true
        WHERE f.workspace_id=:ws AND f.person_account_id=:developer AND b.result_id IN (:ids)
          AND\s""" + FeedbackDisplayEvidence.COMMUNICATED + """
        ORDER BY b.result_id,f.id
        """, nativeQuery = true)
    List<OwnFeedback> ownFeedback(long ws, long developer, Collection<UUID> ids);

    // A retracted copy is a note or summary edited to the withdrawal notice, or one that is gone, so it no longer
    // carries the feedback; only a posted copy is linked as the comment to read.
    @Query(
            value = "SELECT feedback_id AS feedbackId,id,kind,external_url AS externalUrl,posted_at AS postedAt"
                    + " FROM feedback_copy WHERE workspace_id=:ws AND feedback_id IN (:ids) AND state='POSTED'"
                    + " AND posted_at IS NOT NULL ORDER BY feedback_id,position,id",
            nativeQuery = true)
    List<OwnCopy> ownCopies(long ws, Collection<UUID> ids);

    interface OwnFeedback {
        UUID getResultId();

        UUID getId();

        FeedbackDestination getDestination();

        FeedbackState getState();

        @Nullable
        Instant getDeliveredAt();

        @Nullable
        FeedbackResolution getResolution();

        @Nullable
        FeedbackUsefulness getUsefulness();

        @Nullable
        String getComment();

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
}
