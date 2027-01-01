package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface CheckCommunicationRepository extends Repository<ReviewCheck, UUID> {
    @Query(value = """
        SELECT DISTINCT f.id,f.destination,f.state,f.delivered_at AS deliveredAt,
          COALESCE((SELECT d.action='WITHDRAW' FROM feedback_decision d WHERE d.workspace_id=f.workspace_id AND d.feedback_id=f.id AND d.action IN ('WITHDRAW','RESTORE') ORDER BY d.decided_at DESC,d.id::text DESC LIMIT 1),false) AS withdrawn
        FROM feedback f JOIN text_source b ON b.feedback_id=f.id AND b.workspace_id=f.workspace_id
        WHERE f.workspace_id=:ws AND b.check_id=:id
        ORDER BY f.id
        """, nativeQuery = true)
    List<BoundFeedback> boundFeedback(long ws, UUID id);

    interface BoundFeedback {
        UUID getId();

        FeedbackDestination getDestination();

        FeedbackState getState();

        @Nullable
        Instant getDeliveredAt();

        boolean getWithdrawn();
    }
}
