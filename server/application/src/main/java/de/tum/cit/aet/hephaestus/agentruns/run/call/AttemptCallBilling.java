package de.tum.cit.aet.hephaestus.agentruns.run.call;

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
     * @param practiceId the practice that the sandbox names for the call
     * @return empty when the attempt may no longer bill a call: the caller opens no row
     */
    Optional<Bill> bill(CallAttempt attempt, @Nullable Long practiceId);

    /** The call's row committed. A failure here cannot refuse the call. */
    default void opened(CallAttempt attempt) {}

    /** The practice's place in the attempt's start order; null for a practice that the attempt does not measure. */
    default @Nullable Integer rank(CallAttempt attempt, long practiceId) {
        return null;
    }

    /**
     * @param reviewId the review that the call works for; null for a turn
     * @param admission the model and price that the attempt froze, as AI Models wrote them; null when it froze none
     * @param practiceId the practice that the sandbox named, only when the attempt measures it
     */
    record Bill(
            @Nullable UUID reviewId,
            @Nullable JsonNode admission,
            @Nullable Long practiceId) {}
}
