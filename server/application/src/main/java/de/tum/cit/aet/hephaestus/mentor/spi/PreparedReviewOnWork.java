package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The review on the work that a review prepared: its summary, its placed notes and the composition trace it retains,
 * which holds the support of each copy and the quiet decisions.
 */
public record PreparedReviewOnWork(
        @Nullable UUID id, @Nullable String summary, List<Note> notes, FeedbackCompositionTrace trace) {
    public PreparedReviewOnWork(@Nullable String summary, List<Note> notes, FeedbackCompositionTrace trace) {
        this(null, summary, notes, trace);
    }

    public PreparedReviewOnWork {
        notes = List.copyOf(notes);
    }

    /** One placed note, at its copy position. */
    public record Note(int position, String body, FeedbackAnchor anchor) {}
}
