package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.mentoring.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.mentoring.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.together.People;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.together.SessionDecided;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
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
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackDecisions {
    private final PointsOnWork points;
    private final ItemPlans plans;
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

    /** The shared session read the news, or one of its texts ended. While a text waits for its end, nothing is known. */
    void work(long workspaceId, long itemId) {
        if (sends.waits(workspaceId, itemId)) return;
        close(
                workspaceId,
                itemId,
                ReviewFeedbackAudience.WORK,
                null,
                Sessions.shared(itemId),
                key -> key.place() == Place.WORK);
    }

    private void person(long workspaceId, long itemId, long person) {
        String name = People.person(person);
        close(
                workspaceId,
                itemId,
                ReviewFeedbackAudience.PERSON,
                person,
                Sessions.personal(workspaceId, person),
                key -> key.place() == Place.PRIVATE && key.person().equals(name));
    }

    private void close(
            long workspaceId,
            long itemId,
            ReviewFeedbackAudience audience,
            @Nullable Long person,
            String session,
            Predicate<EntryKey> own) {
        var said = plans.picture(workspaceId, itemId).entries().stream()
                .filter(entry -> entry.state() == Entry.State.SAID && own.test(entry.key()))
                .map(entry -> entry.key().problem())
                .collect(Collectors.toSet());
        for (UUID review : points.reviews(workspaceId, said))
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
