package de.tum.cit.aet.hephaestus.reviews.review.spi;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * What made Hephaestus start a review, when that is neither an event of the work nor a batch nor a person's own request.
 * Those three have a recorded link of their own, and {@code Review.cause()} names them the same way.
 *
 * @param id names the cause and never a person: the session, the task or the message, not who wrote it
 * @param root the id of the first cause of the chain; null when this cause is the first
 */
public record ReviewCause(
        Source source, String id, @Nullable String root) {
    /** The kinds of causes in the runtime's contract. */
    public enum Source {
        EVENT,
        SCHEDULE,
        PERSON,
        SESSION,
        TASK,
        MESSAGE,
        VERSION,
        RELEASE;

        public String wire() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public ReviewCause {
        if (id.isBlank() || (root != null && root.isBlank())) throw new IllegalArgumentException("A cause has an id");
    }

    public String first() {
        return root == null ? id : root;
    }
}
