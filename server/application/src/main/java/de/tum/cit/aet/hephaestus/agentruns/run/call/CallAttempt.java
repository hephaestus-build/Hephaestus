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
 * @param part the part of the attempt's work that the call sends, whose read the owner's fence checks again; null when
 *     the owner's calls have no parts
 */
public record CallAttempt(
        CallSource source,
        UUID id,
        int number,
        @Nullable UUID runId,
        long workspaceId,
        @Nullable String part) {
    public CallAttempt {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(id, "id");
    }

    /** A call of an owner whose calls have no parts. */
    public CallAttempt(CallSource source, UUID id, int number, @Nullable UUID runId, long workspaceId) {
        this(source, id, number, runId, workspaceId, null);
    }
}
