package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Item reviews as visible to this reader. Call only for work already admitted to that reader, and outside a
 * transaction: the read can ask the tools of the work.
 */
public interface ActivityOutcomes {
    Map<Long, ActivityOutcomeDTO> forReader(long workspaceId, long readerAccountId, Collection<Long> itemIds);

    /** The same account reference Reviews shows the workspace administrator. */
    record ReviewedPersonDTO(@NonNull String id, @NonNull String displayName) {}

    /**
     * Counts by outcome code in this review, at the time of its last result. It counts only checks that this reader may
     * read, so it can count fewer than the review recorded.
     *
     * @param aboutYou those of {@code checkIds} that are about the reader; every other one is about the work
     */
    record ActivityOutcomeDTO(
            @NonNull UUID reviewId,
            @NonNull Instant recordedAt,
            @NonNull List<UUID> checkIds,
            @NonNull List<UUID> aboutYou,
            @NonNull Map<String, Integer> counts,
            @Nullable ReviewedPersonDTO reviewedPerson) {
        public ActivityOutcomeDTO {
            checkIds = List.copyOf(checkIds);
            aboutYou = List.copyOf(aboutYou);
            counts = Map.copyOf(counts);
        }
    }
}
