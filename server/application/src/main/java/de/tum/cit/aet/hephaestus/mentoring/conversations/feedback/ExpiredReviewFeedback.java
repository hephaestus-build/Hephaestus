package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ends the retention of what Hephaestus said to a person after a review ({@link ReviewFeedback}), of their recurring
 * feedback, and of their answers to comments that no Finding keeps any more. The records of the work and of a board
 * name nobody and go with their review.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ExpiredReviewFeedback {
    private final ReviewFeedbackRepository records;
    private final RecurringFeedbackRows recurring;
    private final FeedbackResponseRepository responses;
    private final OwnerScope owners;

    /** Deletes expired records in one workspace and returns their number. */
    @Transactional
    public int delete(long workspaceId, Instant cutoff) {
        owners.ofWorkspaceJob(workspaceId);
        return records.deleteExpired(workspaceId, cutoff)
                + recurring.deleteExpired(workspaceId, cutoff)
                + responses.deleteExpired(workspaceId, cutoff);
    }
}
