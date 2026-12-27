package de.tum.cit.aet.hephaestus.reviews.contract;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The results that a research export may hold. The caller names only people whose research consent it has checked. */
public interface ResearchResults {
    /**
     * The results about these accounts in one workspace, recorded in {@code [from, to)}, with their problems. No
     * result of a team review or a private review is in it. Empty when more than {@code limit} results match:
     * they are counted before a row is read. It runs in the caller's transaction, so it reads the same state as the
     * caller.
     */
    Optional<Found> read(long workspaceId, Set<Long> accounts, Instant from, Instant to, int limit);

    record Found(List<ResultRow> results, List<ProblemRow> problems) {}

    /**
     * {@code legacyCapture} is true for a migrated result: the capture contract was not established for it. Whatever
     * version or end marker it does retain is kept as retained, never cleared or invented.
     */
    record ResultRow(
            UUID id,
            UUID reviewId,
            long practiceId,
            @Nullable Long practiceVersionId,
            long itemId,
            long developerId,
            String outcome,
            @Nullable String severity,
            int evidenceVersion,
            boolean legacyCapture,
            boolean itemVersionRecorded,
            boolean coverageRecorded,
            Instant recordedAt,
            @Nullable Instant endedAt,
            @Nullable String endReason,
            @Nullable String activeMark) {}

    record ProblemRow(UUID id, UUID resultId, int position, String severity) {}
}
