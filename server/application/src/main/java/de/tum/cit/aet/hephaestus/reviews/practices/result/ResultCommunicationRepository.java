package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ResultCommunicationRepository extends Repository<Result, UUID> {
    @Query(value = """
        SELECT DISTINCT f.id,f.destination,f.state,f.delivered_at AS deliveredAt,
          COALESCE((SELECT d.action='WITHDRAW' FROM feedback_decision d WHERE d.workspace_id=f.workspace_id AND d.feedback_id=f.id AND d.action IN ('WITHDRAW','RESTORE') ORDER BY d.decided_at DESC,d.id::text DESC LIMIT 1),false) AS withdrawn
        FROM feedback f JOIN feedback_basis b ON b.feedback_id=f.id AND b.workspace_id=f.workspace_id
        WHERE f.workspace_id=:ws AND b.result_id=:id AND\s""" + TeamAudience.FEEDBACK_AVAILABLE + """
        ORDER BY f.id
        """, nativeQuery = true)
    List<BoundFeedback> boundFeedback(long ws, UUID id, String endedReviews);

    interface BoundFeedback {
        UUID getId();

        FeedbackDestination getDestination();

        FeedbackState getState();

        @Nullable
        Instant getDeliveredAt();

        boolean getWithdrawn();
    }
}
