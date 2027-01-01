package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Hears what became of each accepted change, in the transaction that stores its receipt. */
public interface WorkContributionOutcomes {

    void settled(Settled settled);

    /**
     * @param sequence orders the outcomes of one change, because an uncertain one can be confirmed later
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
     * What became of the write: confirmed, failed, uncertain or not attempted. {@code NOT_ATTEMPTED}: nothing was
     * written, for example because a source of the copy may no longer be used. The caller plans again and is not told
     * which source it was. {@code REMOVED}, {@code RESOLVED} and {@code KEPT_OPEN} say what later happened to a
     * confirmed comment. {@code REMOVED} never says who asked or why.
     */
    enum Outcome {
        CONFIRMED,
        FAILED,
        UNCERTAIN,
        NOT_ATTEMPTED,
        REMOVED,
        RESOLVED,
        KEPT_OPEN
    }
}
