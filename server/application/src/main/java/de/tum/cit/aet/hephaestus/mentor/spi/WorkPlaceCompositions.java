package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The work place of a sealed review, for the mentor's work call (ADR 0121, ADR 0160): the composer's session over the
 * review's work-place handoff and the public history of Hephaestus's own copies on the work, and the check of the
 * model's answer against it. Nothing private reaches the session: a developer's private answer only leaves its point
 * out. Each read of the public history runs under the sealed job's copy admission and indexes the copies it read on the
 * job's receipt, so an erasure that follows finds them. Each method runs its own transactions; the caller holds none.
 */
public interface WorkPlaceCompositions {
    /**
     * The session of the review's work place, or empty when its handoff is gone or its copy authority is refused. The
     * points that the developer answered before the session's cutoff are left out, as the legacy composition leaves
     * them out. When that leaves nothing to compose, the review is quiet and no model is called.
     */
    Optional<Session> prompt(SealedReviewRef review);

    /**
     * Checks the model's {@code check_package} arguments against the prompt it answered, and builds the feedback that
     * the answer composes. Nothing is stored.
     */
    Check check(SealedReviewRef review, Prompt prompt, String arguments);

    /** What the work place offers the mentor's work call. */
    sealed interface Session {
        /** A session to call the model with. */
        record Open(Prompt prompt) implements Session {}

        /**
         * Nothing is left to compose: the developer answered every point that the work place could raise before the
         * cutoff. The review is quiet, as a quiet answer leaves it, and these withheld drafts record that.
         */
        record Quiet(List<FeedbackDraft> drafts) implements Session {
            public Quiet {
                drafts = List.copyOf(drafts);
            }
        }
    }

    /**
     * Whether a prompt of the review may still be sent: the review's handoff is still there, and the sealed job's
     * receipt still vouches for every copy that the prompt read, so it is held and names no person erased since. Each
     * read indexed its copies on that receipt, so this is the check that no text in the prompt was erased after the
     * read. It runs in the caller's transaction, which holds the person-data copy fence, so an erasure that starts
     * after it waits for that transaction.
     */
    boolean vouches(SealedReviewRef review);

    /**
     * One session: the system and input text and the one tool the model may call.
     *
     * @param handoffDigest the digest of the handoff the session read, its basis edge
     * @param publicHistory the public history the session read, as the check reads it again
     * @param answerCutoff the database time before which an answer leaves its point out; the check reads the same
     */
    record Prompt(
            String system,
            String input,
            String toolName,
            String toolDescription,
            String toolParameters,
            String handoffDigest,
            String publicHistory,
            @Nullable String publicationContext,
            Instant answerCutoff) {}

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
