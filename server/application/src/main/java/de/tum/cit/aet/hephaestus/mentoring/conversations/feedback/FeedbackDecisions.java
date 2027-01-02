package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDecided;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionGaveUp;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ends the records of what Hephaestus said after a review ({@link ReviewFeedback}). A review only opens them: the
 * session of the work, and the personal session of each person, decide what is said. A record says that there was no feedback only
 * after its session read the end of the review.
 */
@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackDecisions {
    private final OwnerScope owners;
    private final ItemSends sends;
    private final ReviewFeedbackRepository records;

    /** The news that a review ended. The query of the open records names it too. */
    static String ended(UUID review) {
        return "ended:" + review;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(SessionDecided decided) {
        Long person = decided.person();
        if (person == null) work(decided.workspaceId(), decided.itemId());
        else person(decided.workspaceId(), decided.itemId(), person);
    }

    /** No feedback is written now. A text that a later turn of the session sends replaces this. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void on(SessionGaveUp end) {
        Long person = end.person();
        if (person == null && sends.waits(end.workspaceId(), end.itemId())) return;
        var audience = person == null ? ReviewFeedbackAudience.WORK : ReviewFeedbackAudience.PERSON;
        owners.keepWorkspaceJob(end.workspaceId());
        for (UUID review : records.findWaiting(end.workspaceId(), end.itemId(), audience.name(), person))
            write(end.workspaceId(), review, audience, person, ReviewFeedbackState.SILENT, SilenceReason.NOT_WRITTEN);
    }

    /** The shared session read the news, or one of its texts ended. While a text waits for its end, nothing is known. */
    void work(long workspaceId, long itemId) {
        if (sends.waits(workspaceId, itemId)) return;
        close(workspaceId, itemId, ReviewFeedbackAudience.WORK, null, Sessions.shared(itemId));
    }

    private void person(long workspaceId, long itemId, long person) {
        close(workspaceId, itemId, ReviewFeedbackAudience.PERSON, person, Sessions.personal(workspaceId, person));
    }

    private void close(
            long workspaceId, long itemId, ReviewFeedbackAudience audience, @Nullable Long person, String session) {
        owners.keepWorkspaceJob(workspaceId);
        for (UUID review : records.deliveredReviews(workspaceId, itemId, person))
            write(workspaceId, review, audience, person, ReviewFeedbackState.FEEDBACK, null);
        for (UUID review : records.findDecided(workspaceId, itemId, audience.name(), person, session))
            write(workspaceId, review, audience, person, ReviewFeedbackState.SILENT, SilenceReason.NO_FEEDBACK);
    }

    private void write(
            long workspaceId,
            UUID review,
            ReviewFeedbackAudience audience,
            @Nullable Long person,
            ReviewFeedbackState state,
            @Nullable SilenceReason reason) {
        records.write(
                workspaceId,
                review,
                audience.name(),
                person,
                state.name(),
                reason == null ? null : reason.name(),
                true);
    }
}
