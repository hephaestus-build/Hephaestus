package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.TreeSet;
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

    /** Workspaces with such rows from {@code cutoff} or earlier. */
    @Transactional(readOnly = true)
    public List<Long> workspaces(Instant cutoff) {
        var workspaces = new TreeSet<>(records.workspacesWithExpired(cutoff));
        workspaces.addAll(recurring.workspacesWithExpired(cutoff));
        workspaces.addAll(responses.workspacesWithExpired(cutoff));
        return List.copyOf(workspaces);
    }

    /** Deletes those rows of one workspace and returns their number. */
    @Transactional
    public int delete(long workspaceId, Instant cutoff) {
        owners.ofWorkspaceJob(workspaceId);
        return records.deleteExpired(workspaceId, cutoff)
                + recurring.deleteExpired(workspaceId, cutoff)
                + responses.deleteExpired(workspaceId, cutoff);
    }
}
