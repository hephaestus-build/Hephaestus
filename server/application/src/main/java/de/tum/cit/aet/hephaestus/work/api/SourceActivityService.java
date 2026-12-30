package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityPeopleRangeParams;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityService;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityTeamAccess;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkService.Admitted;
import de.tum.cit.aet.hephaestus.work.api.SourceActivityDTO.SourceActionDTO;
import de.tum.cit.aet.hephaestus.work.api.SourceActivitySummaryDTO.SourceActivityCountDTO;
import de.tum.cit.aet.hephaestus.work.api.SourceActivitySummaryDTO.SourceActivityPeriodDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmWorkDetail;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes.ActivityOutcomeDTO;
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
    private static final int HISTORY = 20;
    private final ActivityTeamAccess teams;
    private final ActivityService scm;
    private final ScmWorkDetail code;
    private final List<SourceActivityReader> readers;
    private final List<WorkSources> sources;
    private final List<WorkRelations> links;
    private final WorkDirectoryIndex index;
    private final AdmittedWorkService work;
    private final ActivityOutcomes outcomes;
    private final SystemSecrets secrets;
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

    public CursorPageDTO<SourceActivityDTO> page(
            long workspaceId, PersonAct act, Filters filters, @Nullable String cursor, int size) {
        if (size < 1 || size > 50) throw new InvalidInputException("Choose a page size from 1 to 50.");
        var source = filters.source();
        var params = filters.range();
        if (source != null && !validSource(source)) throw new InvalidInputException("Select a work source.");
        long accountId = act.requireSelf();
        var scope = new SourceActivityCursor.Scope(workspaceId, accountId, filters);
        var position = cursor == null ? null : scope.decode(secrets, cursor);
        var pinned = position == null
                ? params
                : new ActivityPeopleRangeParams(params.range(), params.from(), position.end());
        var range = resolve(pinned);
        var rows = new ArrayList<Row>();
        var query = new SourceActivityReader.Query(
                workspaceId,
                accountId,
                range,
                filters.own(),
                source,
                position == null ? null : position.before(),
                size + 1,
                false,
                teams.resolve(workspaceId, filters.team()));
        for (var reader : readers) rows.addAll(collect(reader, act, query));
        rows.addAll(repositoryRows(act, query));
        // Two readers claiming the same item cannot establish which account of its history to use.
        var frequency = rows.stream().collect(Collectors.groupingBy(Row::id, Collectors.counting()));
        rows.removeIf(row -> frequency.getOrDefault(row.id(), 0L) != 1L);
        rows.sort(Comparator.comparing(Row::position, ORDER));
        var selected = rows.stream().limit(size + 1L).toList();
        if (selected.isEmpty()) return CursorPageDTO.empty();
        var ids = selected.stream().map(Row::id).toList();
        var roots = selected.stream()
                .filter(row -> row.scm() != null)
                .collect(Collectors.toMap(
                        row -> row.root().ref(),
                        row -> Objects.requireNonNull(
                                Objects.requireNonNull(row.scm()).work())));
        var details =
                roots.isEmpty() ? Map.<Long, ScmWorkDetail.Summary>of() : code.summaries(workspaceId, accountId, roots);
        var admitted = outcomes.forReader(workspaceId, accountId, ids);
        var relations = relations(workspaceId, accountId, selected);
        var current = work.recheck(
                workspaceId,
                act,
                selected.stream().map(Row::root).toList(),
                relations.values().stream().flatMap(List::stream).toList());
        var visible =
                selected.stream().filter(row -> current.containsKey(row.id())).toList();
        var content = visible.stream()
                .limit(size)
                .map(row -> row.dto(
                        relations.getOrDefault(row.id(), List.of()).stream()
                                .anyMatch(peer -> current.containsKey(Long.valueOf(peer.id()))),
                        admitted.get(row.id()),
                        details.get(row.id())))
                .toList();
        return new CursorPageDTO<>(
                content,
                visible.size() > size
                        ? scope.encode(
                                secrets, range.to(), visible.get(size - 1).position())
                        : null);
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

    private List<Row> repositoryRows(PersonAct act, SourceActivityReader.Query query) {
        var page = scm.sourceWork(query);
        if (page.isEmpty()) return List.of();
        var byId = page.stream()
                .collect(Collectors.toMap(row -> Long.valueOf(Objects.requireNonNull(row.itemId())), row -> row));
        var current = index.current(query.workspaceId(), act, List.copyOf(byId.keySet()));
        var result = new ArrayList<Row>();
        for (var root : work.admit(query.workspaceId(), query.accountId(), List.copyOf(current.values()))) {
            var row = byId.get(root.ref().itemId());
            if (row == null
                    || row.work() == null
                    || !root.ref().kind().isRepositoryWork()
                    || !root.item().reference().equals(row.work().reference())) continue;
            var actors = new HashMap<Long, Visible>();
            for (var actor : row.people())
                if (actor.reference() instanceof Visible person) actors.put(actor.id(), person);
            var author = row.work().author();
            var entry = new Entry(
                    root.ref(),
                    author != null && author.reference() instanceof Visible person ? person : null,
                    row.occurrences().stream()
                            .map(event -> new SourceOccurrenceDTO(
                                    event.kind().name(),
                                    event.occurredAt(),
                                    actor(event, actors),
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    event.url()))
                            .toList(),
                    row.actions().stream()
                            .collect(Collectors.toMap(action -> action.kind().name(), action -> action.count())));
            if (inRange(entry, query.range())) result.add(new Row(root, entry, row));
        }
        return result;
    }

    /** Who did it. An outcome counts for the author, but the author did not have to be the one who merged or closed it. */
    private static @Nullable Visible actor(ActivityWorkDTO.ActivityOccurrenceDTO event, Map<Long, Visible> credited) {
        return switch (event.kind()) {
            case PULL_REQUEST_MERGED, PULL_REQUEST_CLOSED, ISSUE_CLOSED ->
                event.actedBy() != null && event.actedBy().reference() instanceof Visible person ? person : null;
            default -> credited.get(event.actorId());
        };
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

    private Map<Long, List<AdmittedWorkItemDTO>> relations(long workspaceId, long accountId, List<Row> rows) {
        var roots = rows.stream()
                .filter(row -> row.scm() == null)
                .map(Row::root)
                .filter(root -> root.ref().connectionId() != null)
                .map(root -> new WorkRelations.Root(root.ref(), root.item().reference(), root.revision()))
                .toList();
        var result = new HashMap<Long, List<AdmittedWorkItemDTO>>();
        if (!roots.isEmpty()) {
            for (var source : links) {
                var related = source.related(workspaceId, accountId, roots);
                for (var root : roots) {
                    var id = root.item().itemId();
                    for (var relation : related.getOrDefault(id, List.of())) {
                        var reference = relation.item().reference();
                        if ("AVAILABLE".equals(reference.availability())
                                && reference.origin().equals(root.reference().origin()))
                            result.computeIfAbsent(id, ignored -> new ArrayList<>())
                                    .add(relation.item());
                    }
                }
            }
        }
        return result;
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
            for (var root : work.admit(query.workspaceId(), query.accountId(), candidates)) {
                var entry = entries.get(root.ref().itemId());
                if (entry != null
                        && entry.item().equals(root.ref())
                        && (entry.expectedRevision() == null
                                || entry.expectedRevision().equals(root.revision()))
                        && (query.source() == null
                                || root.item().reference().origin().sourceKey().equals(query.source())))
                    result.add(new Row(root, entry, null));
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

    private record Row(Admitted root, Entry entry, @Nullable ActivityWorkDTO scm) {
        long id() {
            return entry.item().itemId();
        }

        Position position() {
            return SourceActivityService.position(entry);
        }

        private @Nullable Visible person(@Nullable Visible value) {
            return value != null
                            && value.origin().equals(root.item().reference().origin())
                            && "person".equals(value.kind())
                            && "AVAILABLE".equals(value.availability())
                    ? value
                    : null;
        }

        SourceActivityDTO dto(
                boolean linked, @Nullable ActivityOutcomeDTO outcome, ScmWorkDetail.@Nullable Summary details) {
            var events = entry.occurrences().stream()
                    .limit(HISTORY)
                    .map(event -> new SourceOccurrenceDTO(
                            event.kind(),
                            event.occurredAt(),
                            person(event.actor()),
                            null,
                            null,
                            null,
                            null,
                            null,
                            event.url()))
                    .toList();
            var actions = entry.counts().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .map(count -> new SourceActionDTO(count.getKey(), count.getValue()))
                    .toList();
            int total = actions.stream().mapToInt(SourceActionDTO::count).sum();
            var facts = entry.facts();
            var participants = facts == null ? null : facts.participants();
            if (participants != null && participants.stream().anyMatch(value -> person(value) == null))
                participants = null;
            return new SourceActivityDTO(
                    root.item().id(),
                    root.item().reference().withItemId(root.item().id()),
                    person(entry.author()),
                    events,
                    actions,
                    total - events.size(),
                    scm == null ? linked : scm.hasLinkedWork(),
                    outcome,
                    scm == null
                            ? null
                            : new ActivityWorkDTO(
                                    scm.id(),
                                    scm.work(),
                                    scm.actions(),
                                    scm.lastOccurredAt(),
                                    scm.people(),
                                    scm.occurrences(),
                                    scm.itemId(),
                                    scm.hasLinkedWork(),
                                    outcome),
                    facts == null ? null : facts.replyCount(),
                    participants,
                    facts == null ? null : person(facts.lastEditor()),
                    facts == null ? null : facts.stickyCount(),
                    scm == null || scm.work() == null ? null : scm.work().checks(),
                    details == null ? null : details.approvalCount(),
                    details == null ? null : details.labels());
        }
    }
}
