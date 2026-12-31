package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityPeopleRangeParams;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityTeamAccess;
import de.tum.cit.aet.hephaestus.work.api.SourceActivitySummaryDTO.SourceActivityCountDTO;
import de.tum.cit.aet.hephaestus.work.api.SourceActivitySummaryDTO.SourceActivityPeriodDTO;
import de.tum.cit.aet.hephaestus.work.api.WorkAdmission.Admitted;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Entry;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Position;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkSources;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class SourceActivityService {
    private static final Comparator<Position> ORDER = Comparator.comparing(Position::at)
            .thenComparingLong(Position::itemId)
            .reversed();
    private final ActivityTeamAccess teams;
    private final List<SourceActivityReader> readers;
    private final List<WorkSources> sources;
    private final WorkDirectoryIndex index;
    private final AdmittedWorkService work;
    private final WorkAdmission admission;
    private final Clock clock;

    public List<ProviderReference> sources(long workspaceId, PersonAct act) {
        return sources.stream()
                .flatMap(source -> source.forMember(workspaceId, act.requireSelf()).stream())
                .distinct()
                .sorted(Comparator.comparing(ProviderReference.Origin::sourceKey))
                .<ProviderReference>map(origin -> origin.tool(null, false))
                .toList();
    }

    record Filters(
            ActivityPeopleRangeParams range,
            boolean own,
            @Nullable String source,
            @Nullable String team) {
        Filters(ActivityPeopleRangeParams range, boolean own, @Nullable String source) {
            this(range, own, source, null);
        }
    }

    private TimeRange resolve(ActivityPeopleRangeParams pinned) {
        TimeRange range;
        try {
            range = pinned.resolve(clock, () -> Instant.EPOCH);
            if (range.from().isBefore(Instant.EPOCH) || !range.to().isBefore(Instant.parse("+10000-01-01T00:00:00Z")))
                throw new InvalidInputException("Choose dates between 1970 and 9999.");
        } catch (DateTimeException ignored) {
            throw new InvalidInputException("Choose dates between 1970 and 9999.");
        }
        return range;
    }

    private record Counted(Admitted root, Map<SourceActivityReader.Day, Integer> days) {}

    private record Key(ProviderReference.Origin origin, SourceActivityReader.Day day) {}

    public SourceActivitySummaryDTO summary(long workspaceId, PersonAct act, Filters filters) {
        if (filters.source() != null && !validSource(filters.source()))
            throw new InvalidInputException("Select a work source.");
        var range = resolve(filters.range());
        var previousStart = range.from().minus(Duration.between(range.from(), range.to()));
        var team = teams.resolve(workspaceId, filters.team());
        var current = count(workspaceId, act, filters, range, team);
        var previous = "all".equals(filters.range().range()) || previousStart.isBefore(Instant.EPOCH)
                ? null
                : count(workspaceId, act, filters, new TimeRange(previousStart, range.from()), team);
        // Finish all live provider calls before rechecking the access proofs for either period.
        return new SourceActivitySummaryDTO(
                current.finish(workspaceId, act, work),
                previous == null ? null : previous.finish(workspaceId, act, work));
    }

    private Period count(
            long workspaceId,
            PersonAct act,
            Filters filters,
            TimeRange range,
            SourceActivityReader.@Nullable Team team) {
        var items = new HashMap<Long, Counted>();
        var ambiguous = new HashSet<Long>();
        for (var reader : readers) {
            var query = new SourceActivityReader.Query(
                    workspaceId,
                    act.requireSelf(),
                    range,
                    filters.own(),
                    filters.source(),
                    null,
                    WorkDirectoryIndex.BATCH,
                    true,
                    team);
            while (true) {
                var rows = collect(reader, act, query);
                for (var row : rows) {
                    if (items.put(row.id(), new Counted(row.root(), row.entry().dailyCounts())) != null)
                        ambiguous.add(row.id());
                }
                if (rows.size() < query.limit()) break;
                query = query.after(rows.stream().map(Row::position).max(ORDER).orElseThrow());
            }
        }
        ambiguous.forEach(items::remove);
        return new Period(range, List.copyOf(items.values()));
    }

    private record Period(TimeRange range, List<Counted> items) {
        SourceActivityPeriodDTO finish(long workspaceId, PersonAct act, AdmittedWorkService work) {
            Map<Key, Long> totals = new HashMap<>();
            for (int i = 0; i < items.size(); i += WorkDirectoryIndex.BATCH) {
                var batch = items.subList(i, Math.min(i + WorkDirectoryIndex.BATCH, items.size()));
                var current = work.recheck(
                        workspaceId, act, batch.stream().map(Counted::root).toList(), List.of());
                for (var item : batch) {
                    if (!current.containsKey(item.root().ref().itemId())) continue;
                    var origin = item.root().item().reference().origin();
                    item.days().forEach((day, n) -> totals.merge(new Key(origin, day), n.longValue(), Long::sum));
                }
            }
            var counts = totals.entrySet().stream()
                    .map(row -> new SourceActivityCountDTO(
                            row.getKey().origin(),
                            row.getKey().day().day(),
                            row.getKey().day().kind(),
                            row.getValue()))
                    .sorted(Comparator.comparing(SourceActivityCountDTO::day)
                            .thenComparing(row -> row.origin().sourceKey())
                            .thenComparing(SourceActivityCountDTO::kind))
                    .toList();
            return new SourceActivityPeriodDTO(range.from(), range.to(), counts);
        }
    }

    private static boolean validSource(String source) {
        if (source.matches("submission:[A-Z][A-Z0-9_]{0,15}")) return true;
        if (!source.matches("[1-9][0-9]{0,18}")) return false;
        try {
            return Long.parseLong(source) > 0;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    // Seek past rows withdrawn between the provider read and the item read. A hidden row cannot prove a next page.
    private List<Row> collect(SourceActivityReader reader, PersonAct act, SourceActivityReader.Query query) {
        var result = new ArrayList<Row>();
        var before = query.before();
        while (result.size() < query.limit()) {
            var batch = reader.activity(query.after(before));
            if (batch.isEmpty()) break;
            var entries = new HashMap<Long, Entry>();
            for (var entry : batch) {
                if (entry.occurrences().isEmpty()) continue;
                var position = position(entry);
                if (before != null && ORDER.compare(position, before) <= 0) continue;
                before = position;
                if (entry.item().workspaceId() == query.workspaceId()
                        && !entry.item().kind().isRepositoryWork()
                        && inRange(entry, query.range()))
                    entries.put(entry.item().itemId(), entry);
            }
            if (entries.isEmpty()) break;
            var current = index.current(query.workspaceId(), act, List.copyOf(entries.keySet()));
            var candidates = entries.values().stream()
                    .map(entry -> current.get(entry.item().itemId()))
                    .filter(Objects::nonNull)
                    .toList();
            for (var root : admission.admit(query.workspaceId(), query.accountId(), candidates)) {
                var entry = entries.get(root.ref().itemId());
                var stored = current.get(root.ref().itemId());
                if (entry != null
                        && stored != null
                        && entry.item().equals(stored.ref())
                        && (entry.expectedRevision() == null
                                || entry.expectedRevision().equals(root.revision()))
                        && (query.source() == null
                                || root.item().reference().origin().sourceKey().equals(query.source())))
                    result.add(new Row(root, entry));
            }
            if (batch.size() < query.limit()) break;
        }
        return result;
    }

    private static boolean inRange(Entry entry, TimeRange range) {
        var previous = range.to();
        for (var event : entry.occurrences()) {
            if (event.kind().isBlank()
                    || event.occurredAt().isBefore(range.from())
                    || !event.occurredAt().isBefore(range.to())
                    || event.occurredAt().isAfter(previous)) return false;
            previous = event.occurredAt();
        }
        var shown = entry.occurrences().stream()
                .collect(Collectors.groupingBy(SourceOccurrenceDTO::kind, Collectors.counting()));
        return entry.counts().entrySet().stream()
                        .allMatch(count -> !count.getKey().isBlank() && count.getValue() > 0)
                && shown.entrySet().stream()
                        .allMatch(count -> count.getValue() <= entry.counts().getOrDefault(count.getKey(), 0));
    }

    private static Position position(Entry entry) {
        return new Position(
                entry.occurrences().getFirst().occurredAt(), entry.item().itemId());
    }

    private record Row(Admitted root, Entry entry) {
        long id() {
            return entry.item().itemId();
        }

        Position position() {
            return SourceActivityService.position(entry);
        }
    }
}
