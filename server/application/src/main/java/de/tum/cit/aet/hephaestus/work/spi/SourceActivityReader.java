package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** One row per readable item, ordered by latest admitted occurrence and item ID, both descending. */
public interface SourceActivityReader {
    /** Fill up to limit, strictly after the cursor. Apply access, exact source, range and own before grouping. */
    List<Entry> activity(Query query);

    record Team(Set<Long> accountIds, Set<Long> actorIds, Set<Long> teamIds) {
        public Team {
            accountIds = Set.copyOf(accountIds);
            actorIds = Set.copyOf(actorIds);
            teamIds = Set.copyOf(teamIds);
        }
    }

    record Query(
            long workspaceId,
            long accountId,
            TimeRange range,
            boolean own,
            @Nullable String source,
            @Nullable Position before,
            int limit,
            boolean daily,
            @Nullable Team team) {
        public Instant from() {
            return range.from();
        }

        public Instant to() {
            return range.to();
        }

        public Query(
                long workspaceId,
                long accountId,
                TimeRange range,
                boolean own,
                @Nullable String source,
                @Nullable Position before,
                int limit,
                boolean daily) {
            this(workspaceId, accountId, range, own, source, before, limit, daily, null);
        }

        public Query(
                long workspaceId,
                long accountId,
                TimeRange range,
                boolean own,
                @Nullable String source,
                @Nullable Position before,
                int limit) {
            this(workspaceId, accountId, range, own, source, before, limit, false);
        }

        public Query after(@Nullable Position position) {
            return new Query(workspaceId, accountId, range, own, source, position, limit, daily, team);
        }
    }

    record Day(LocalDate day, String kind) {
        public static Day of(SourceOccurrenceDTO event) {
            return new Day(LocalDate.ofInstant(event.occurredAt(), ZoneOffset.UTC), event.kind());
        }
    }

    record Position(Instant at, long itemId) {}

    record Facts(
            @Nullable Integer replyCount,
            @Nullable List<Visible> participants,
            @Nullable Visible lastEditor,
            @Nullable Integer stickyCount) {}

    /** Newest first. Counts include older readable occurrences in the same range and scope. */
    record Entry(
            ItemRef item,
            @Nullable Visible author,
            List<SourceOccurrenceDTO> occurrences,
            Map<String, Integer> counts,
            @Nullable String expectedRevision,
            Map<Day, Integer> daily,
            @Nullable Facts facts) {
        public Entry withFacts(Facts value) {
            return new Entry(item, author, occurrences, counts, expectedRevision, daily, value);
        }

        public Entry(
                ItemRef item,
                @Nullable Visible author,
                List<SourceOccurrenceDTO> occurrences,
                Map<String, Integer> counts,
                @Nullable String expectedRevision) {
            this(item, author, occurrences, counts, expectedRevision, Map.of(), null);
        }

        /** A daily read includes the full history or one representative with a count for each day and kind. */
        public Map<Day, Integer> dailyCounts() {
            var days = daily.isEmpty()
                    ? occurrences.stream().collect(Collectors.groupingBy(Day::of, Collectors.summingInt(event -> 1)))
                    : daily;
            var totals = days.entrySet().stream()
                    .collect(Collectors.groupingBy(
                            day -> day.getKey().kind(), Collectors.summingInt(Map.Entry::getValue)));
            if (!totals.equals(counts)
                    || days.values().stream().anyMatch(value -> value <= 0)
                    || !days.keySet().equals(occurrences.stream().map(Day::of).collect(Collectors.toSet())))
                throw new IllegalStateException("Incomplete daily activity");
            return days;
        }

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
