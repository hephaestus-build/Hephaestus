package de.tum.cit.aet.hephaestus.agentruns.run.call;

import de.tum.cit.aet.hephaestus.agentruns.run.model.AttemptWork;
import java.io.Serial;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** What the ledger row of an attempt's call names. */
public interface AttemptCallBilling extends CallOwner {
    /**
     * Reads what the call's row names, in the transaction that opens the row, and holds there what keeps an erasure
     * from missing the row.
     *
     * @param session the step and practice that the sandbox names, if any
     * @throws StepRefused when this call names work that the attempt cannot bill
     * @return empty when the attempt may no longer bill a call: the caller opens no row
     */
    Optional<Bill> bill(CallAttempt attempt, @Nullable PracticeSession session);

    /** The call's row committed. A failure here cannot refuse the call. */
    default void opened(CallAttempt attempt) {}

    /** The practice's place in the attempt's start order; null for a practice that the attempt does not measure. */
    default @Nullable Integer rank(CallAttempt attempt, long practiceId) {
        return null;
    }

    /** The step or its practice is wrong for this call. The attempt can still make other calls. */
    final class StepRefused extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    /** @param stepId the workflow step whose session makes the call; null for a practice outside a workflow */
    record PracticeSession(@Nullable UUID stepId, long practiceId) {}

    /**
     * @param reviewId the review that the call works for; null for a turn
     * @param admission the model and price that the attempt froze, as AI Models wrote them; null when it froze none
     * @param session the practice verified against the job's assignments
     * @param limit the work available to the practice in this attempt, for a call of a step
     */
    record Bill(
            @Nullable UUID reviewId,
            @Nullable JsonNode admission,
            @Nullable PracticeSession session,
            @Nullable AttemptWork limit) {}
}
