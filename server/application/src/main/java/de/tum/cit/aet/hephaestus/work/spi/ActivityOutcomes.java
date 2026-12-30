package de.tum.cit.aet.hephaestus.work.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Item reviews as visible to this reader. Call only for work already admitted to that reader. */
public interface ActivityOutcomes {
    Map<Long, ActivityOutcomeDTO> forReader(long workspaceId, long readerAccountId, Collection<Long> itemIds);

    /** The same account reference Reviews shows the workspace administrator. */
    record ReviewedPersonDTO(@NonNull String id, @NonNull String displayName) {}

    /** Counts by outcome code in this review, at the time of its last result. */
    record ActivityOutcomeDTO(
            @NonNull UUID reviewId,
            @NonNull Instant recordedAt,
            @NonNull List<UUID> resultIds,
            @NonNull Map<String, Integer> counts,
            @Nullable ReviewedPersonDTO reviewedPerson) {
        public ActivityOutcomeDTO {
            resultIds = List.copyOf(resultIds);
            counts = Map.copyOf(counts);
        }
    }
}
