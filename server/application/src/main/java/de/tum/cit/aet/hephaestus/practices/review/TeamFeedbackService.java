package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.TeamFeedbackPort;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamFeedbackService implements TeamFeedbackPort {
    private final TeamFeedbackRepository feedback;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryHoldReview(long workspaceId, UUID reviewId) {
        return feedback.tryHoldReview(workspaceId, reviewId).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void delivered(long workspaceId, UUID reviewId) {
        record(workspaceId, reviewId, TeamFeedbackState.DELIVERED, null);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void withheld(long workspaceId, UUID reviewId, Enum<?> reason) {
        record(workspaceId, reviewId, TeamFeedbackState.WITHHELD, reason.name());
    }

    private void record(long workspaceId, UUID reviewId, TeamFeedbackState state, @Nullable String reason) {
        if (feedback.insert(workspaceId, reviewId, state.name(), reason) == 1) return;
        // A statement of its own: under READ COMMITTED it sees the row that the insert waited for.
        var recorded = feedback.findOutcome(workspaceId, reviewId)
                .orElseThrow(() -> new IllegalStateException("The review does not belong to this workspace."));
        if (!recorded.equals(new TeamFeedbackRepository.Outcome(state, reason)))
            throw new IllegalStateException("The team feedback of this review already ended another way.");
    }
}
