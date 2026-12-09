package de.tum.cit.aet.hephaestus.practices.feedback;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class FeedbackRecipientAccess {
    private final FeedbackRepository feedback;

    /** A team review's feedback reads as unknown (ADR 0167 decision 3). The caller owns the transaction. */
    @CanIgnoreReturnValue
    Feedback requireShown(long workspaceId, UUID feedbackId, long developerId, boolean lock) {
        // Check the audience without loading a managed copy of the feedback before taking its lock.
        if (feedback.findShownIds(workspaceId, List.of(feedbackId)).isEmpty()) {
            throw new EntityNotFoundException("Feedback", feedbackId.toString());
        }
        return (lock
                        ? feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId)
                        : feedback.findByIdAndWorkspaceId(feedbackId, workspaceId))
                .filter(row -> row.getDeveloperId() == developerId && row.getDeliveredAt() != null)
                .orElseThrow(() -> new EntityNotFoundException("Feedback", feedbackId.toString()));
    }
}
