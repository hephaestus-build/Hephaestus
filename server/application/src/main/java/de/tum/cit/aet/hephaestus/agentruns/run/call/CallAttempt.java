package de.tum.cit.aet.hephaestus.agentruns.run.call;

import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The attempt that a model call bills.
 *
 * @param id the {@code review_job} id, the {@code conversation_turn} id or the mentor attempt's id
 * @param number the attempt's number as its ledger rows hold it: a review's attempt, or the epoch of a turn's claim or
 *     of a mentor attempt's lease
 * @param runId the run whose claim made the call; null for a mentor attempt
 */
public record CallAttempt(
        CallSource source, UUID id, int number, @Nullable UUID runId, long workspaceId) {
    public CallAttempt {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(id, "id");
    }
}
