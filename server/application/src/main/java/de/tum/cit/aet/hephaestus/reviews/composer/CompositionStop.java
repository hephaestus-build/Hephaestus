package de.tum.cit.aet.hephaestus.reviews.composer;

import java.util.Arrays;
import java.util.Locale;
import org.springframework.modulith.NamedInterface;

/**
 * Why a destination ended without composed feedback. A cause that another attempt would meet again is recorded at
 * once as a withholding with the most specific reason; a passing one hands the attempt on, and the attempt at the retry
 * limit records it instead.
 */
@NamedInterface(name = "spi", propagate = false)
public enum CompositionStop {
    /** The workspace's AI choice no longer permits the model. */
    NO_AI(false),
    /** The budget that funds the attempt is spent. */
    BUDGET(false),
    /**
     * The composition deadline passed. It hands the attempt on: under load the model calls wait for the shared call
     * pool, so the window runs out on calls that never ran, and a new attempt composes only the destinations still
     * open, in a fresh window. Withholding at once let one destination be delivered while another of the same review
     * was withheld for a cause that a later attempt does not meet.
     */
    DEADLINE(true),
    /** The review's model is no longer available to the workspace. */
    MODEL_UNAVAILABLE(false),
    /** The review never had a feedback model. */
    NO_MODEL(false),
    /** The provider refused the request itself, such as a revoked key. */
    MODEL_REFUSED(false),
    /** The inputs exceed the model's context window. */
    CONTEXT_WINDOW(false),
    /** The server refused to publish the review on the work; its withholding records the server's reason. */
    PUBLICATION_REFUSED(false),
    /** The model decided nothing for the destination, within its calls and after it was asked once more. */
    NO_DECISION(false),
    /** The model-call or quiet-edit budget is spent. Posted copies stay in place. */
    STEP_LIMIT(false),
    /** The inputs the review was measured from are no longer retained. */
    INPUTS_GONE(false),
    /** The inputs the review was measured from were erased. */
    INPUTS_ERASED(false),
    /** The attempts the review may use ran out; the attempt after the limit composes nothing. */
    RETRIES_EXHAUSTED(false),
    /** The provider failed past the session's calls or deadline. */
    PROVIDER(true),
    /** The shared endpoint could not grant model capacity before the attempt ended. */
    CAPACITY(true),
    /** The server could not read where the destination routes. */
    ROUTING_UNAVAILABLE(true),
    /** Composition failed for a reason it did not expect. */
    UNEXPECTED(true),
    /**
     * The review is of a board, and board reviews are off in the workspace. It never says {@link #NO_AI}: no member chose
     * it.
     */
    BOARD_REVIEWS_OFF(false);

    private final boolean passing;

    CompositionStop(boolean passing) {
        this.passing = passing;
    }

    /** Whether another attempt may compose what this cause left open. */
    public boolean passing() {
        return passing;
    }

    /**
     * Whether a composer loop may report this cause. The others only the server observes: the attempts it counts, the
     * routing it reads, the model it resolves and the board review switch.
     */
    public static boolean loopReported(String name) {
        return switch (name) {
            case "NO_MODEL", "RETRIES_EXHAUSTED", "ROUTING_UNAVAILABLE", "MODEL_UNAVAILABLE", "BOARD_REVIEWS_OFF" ->
                false;
            default -> Arrays.stream(values()).anyMatch(stop -> stop.name().equals(name));
        };
    }

    /** The metric tag value. */
    public String tag() {
        return name().toLowerCase(Locale.ROOT);
    }
}
