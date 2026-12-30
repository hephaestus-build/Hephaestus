package de.tum.cit.aet.hephaestus.mentor.feedback;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Hears what became of each accepted change, in the transaction that stores its receipt. */
public interface WorkContributionOutcomes {

    void settled(Settled settled);

    /**
     * @param sequence orders the outcomes of one change, because an unknown one can be confirmed later
     */
    record Settled(
            long workspaceId,
            long itemId,
            String key,
            UUID copyId,
            long sequence,
            Outcome outcome,
            @Nullable String url,
            Instant at) {}

    /**
     * {@code REMOVED} never says who asked or why. {@code NOT_SENT}: a source of the copy may no longer be used, so
     * nothing was written, and the caller plans again without saying which source it was.
     */
    enum Outcome {
        CONFIRMED,
        FAILED,
        NOT_SENT,
        UNKNOWN,
        REMOVED,
        RESOLVED,
        KEPT_OPEN
    }
}
