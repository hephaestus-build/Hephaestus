package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The work place of a sealed review, for the mentor's work call (ADR 0121, ADR 0160): the composer's session over the
 * review's work-place handoff and the public history of Hephaestus's own copies on the work, and the check of the
 * model's answer against it. Nothing private reaches the session. Each read of the public history runs under the
 * sealed job's copy admission and indexes the copies it read on the job's receipt, so an erasure that follows finds
 * them. Each method runs its own transactions; the caller holds none.
 */
public interface WorkPlaceCompositions {
    /** The session of the review's work place, or empty when its handoff is gone or its copy authority is refused. */
    Optional<Prompt> prompt(SealedReviewRef review);

    /**
     * Checks the model's {@code check_package} arguments against the prompt it answered, and builds the feedback that
     * the answer composes. Nothing is stored.
     */
    Check check(SealedReviewRef review, Prompt prompt, String arguments);

    /**
     * One session: the system and input text and the one tool the model may call.
     *
     * @param handoffDigest the digest of the handoff the session read, its basis edge
     * @param publicHistory the public history the session read, as the check reads it again
     */
    record Prompt(
            String system,
            String input,
            String toolName,
            String toolDescription,
            String toolParameters,
            String handoffDigest,
            String publicHistory,
            @Nullable String publicationContext) {}

    /** What a check found. */
    sealed interface Check {
        /** The answer composes this feedback; an empty list is a quiet review. */
        record Checked(List<FeedbackDraft> drafts) implements Check {
            public Checked {
                drafts = List.copyOf(drafts);
            }
        }

        /** The answer was refused, for these reasons; nothing it composed may be kept. */
        record Refused(List<String> errors) implements Check {
            public Refused {
                errors = List.copyOf(errors);
            }
        }
    }
}
