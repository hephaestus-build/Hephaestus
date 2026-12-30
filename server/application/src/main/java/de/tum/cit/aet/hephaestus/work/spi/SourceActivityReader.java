package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** One row per readable item, ordered by latest admitted occurrence and item ID, both descending. */
public interface SourceActivityReader {
    /** Fill up to limit, strictly after the cursor. Apply access, exact source, range and own before grouping. */
    List<Entry> activity(Query query);

    record Query(
            long workspaceId,
            long accountId,
            TimeRange range,
            boolean own,
            @Nullable String source,
            @Nullable Position before,
            int limit) {}

    record Position(Instant at, long itemId) {}

    /** Newest first. Counts include older readable occurrences in the same range and scope. */
    record Entry(
            ItemRef item,
            @Nullable Visible author,
            List<SourceOccurrenceDTO> occurrences,
            Map<String, Integer> counts,
            @Nullable String expectedRevision) {
        public Entry(
                ItemRef item,
                @Nullable Visible author,
                List<SourceOccurrenceDTO> occurrences,
                Map<String, Integer> counts) {
            this(item, author, occurrences, counts, null);
        }

        public Entry(ItemRef item, @Nullable Visible author, List<SourceOccurrenceDTO> occurrences) {
            this(item, author, occurrences, counts(occurrences), null);
        }

        public Entry(
                ItemRef item,
                @Nullable Visible author,
                List<SourceOccurrenceDTO> occurrences,
                String expectedRevision) {
            this(item, author, occurrences, counts(occurrences), expectedRevision);
        }

        private static Map<String, Integer> counts(List<SourceOccurrenceDTO> events) {
            return events.stream()
                    .collect(Collectors.groupingBy(SourceOccurrenceDTO::kind, Collectors.summingInt(event -> 1)));
        }
    }
}
