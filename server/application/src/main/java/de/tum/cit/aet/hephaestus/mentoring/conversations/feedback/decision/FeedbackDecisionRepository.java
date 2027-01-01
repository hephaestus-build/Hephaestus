package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.decision;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackVisibilitySql;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface FeedbackDecisionRepository extends JpaRepository<FeedbackDecision, UUID> {

    List<FeedbackDecision> findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(long workspaceId, UUID feedbackId);

    interface Visibility {
        UUID getFeedbackId();

        FeedbackDecisionAction getAction();

        Instant getDecidedAt();

        @Nullable
        Long getActorAccountId();
    }

    @Query(
            value = "SELECT f.id AS feedbackId,d.action AS action,d.decided_at AS decidedAt,"
                    + "d.actor_account_id AS actorAccountId FROM feedback f "
                    + "JOIN LATERAL (" + FeedbackVisibilitySql.LATEST + ") d ON true "
                    + "WHERE f.workspace_id=:workspaceId AND f.id IN (:feedbackIds)",
            nativeQuery = true)
    List<Visibility> findCurrentVisibilityForFeedbackIds(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);
}
