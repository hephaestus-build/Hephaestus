package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader.History;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO.WorkCountBeforeDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.WorkActivity.Latest;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.WorkItemRowRepository.Filter;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkCountsDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkCountsDTO.IncompleteToolDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkCountsDTO.WorkCountGroupDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkCountsDTO.WorkLatestDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkDurationsDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkDurationsDTO.WorkDurationGroupDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkDurationsDTO.WorkQuartilesDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonKeys;
import de.tum.cit.aet.hephaestus.context.queries.workspace.MemberWorkSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeIdCursor;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The list of work, its counts and its durations for one reader. All three resolve a {@link WorkItemQuery} the same
 * way: stored work is read through {@link WorkItemRowRepository}, and what happened in a period through {@link WorkActivity}.
 * Both can ask a tool, so no transaction is open here.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class WorkReads {
    private static final int MAX_SIZE = 50;
    private static final Set<String> COUNTED_BY = Set.of("type", "status", "person", "stage", "day", "week");
    private static final Set<String> ACTIVITY_BY = Set.of("type", "person", "event", "day", "week");
    private static final Set<String> MEASURED_BY = Set.of("type");
    /** One of these must narrow a list: work of all tools and people is no list that anybody reads. */
    private static final Set<String> NARROWING = Set.of(
            "tool", "type", "person", "status", "stage", "measure", "q", "repository", "project", "team", "group");

    private final WorkItemRowRepository rows;
    private final WorkActivity activity;
    private final WorkTypes types;
    private final AdmittedWorkService admitted;
    private final PeopleService people;
    private final WorkTeams teams;
    private final MemberWorkSources sources;
    private final Clock clock;

    static void requirePageSize(int size) {
        if (size < 1 || size > MAX_SIZE) throw new InvalidInputException("Choose a page size from 1 to 50.");
    }

    /** @return whether the oldest opening comes first, and not the latest change */
    private static boolean oldestFirst(@Nullable String sort) {
        if (sort != null && !Set.of("-lastEventAt", "openedAt").contains(sort))
            throw new InvalidInputException("Sort by -lastEventAt or by openedAt.");
        return "openedAt".equals(sort);
    }

    /**
     * The list at the address of a tool: the same question and the same access as the list of all tools. The tool adds
     * its own facts to the rows.
     *
     * @throws EntityNotFoundException for a person or a place that the reader cannot see, as for one that is not there
     */
    public ToolWork.Page list(
            long workspaceId,
            PersonAct act,
            ToolWork tool,
            Map<String, List<String>> parameters,
            ToolWork.Paging paging) {
        requirePageSize(paging.size());
        boolean oldestFirst = oldestFirst(paging.sort());
        var query = WorkItemQuery.parse(parameters, Set.of("sort", "cursor", "size"), tool);
        requirePersonOfRole(query, List.of());
        long accountId = act.requireSelf();
        var filter = filter(accountId, query, List.of());
        requireSeen(workspaceId, accountId, query);
        requirePlaces(workspaceId, accountId, query);
        var listed = rows.page(
                workspaceId, accountId, filter, oldestFirst, TimeIdCursor.decode(paging.cursor()), paging.size());
        return new ToolWork.Page(
                listed.content().stream()
                        .map(row -> {
                            var stored = Objects.requireNonNull(listed.stored().get(row.id()));
                            return new ToolWork.Row(row, stored.sourceId(), stored.files());
                        })
                        .toList(),
                listed.next() == null ? null : listed.next().encode());
    }

    /** Count the same selection as the tool list. Group all places at once, also for the weekly series. */
    public ToolWork.Summary insights(
            long workspaceId, PersonAct act, ToolWork tool, String place, Map<String, List<String>> parameters) {
        long accountId = act.requireSelf();
        var query = WorkItemQuery.parse(parameters, Set.of(), tool);
        if (query.has("from") && !query.has("stage")) query = query.with("stage", "opened");
        boolean issues = tool.type().endsWith(".issue");
        if (issues && query.changesOnly()) return new ToolWork.Summary(null, Map.of(), List.of());
        requireSeen(workspaceId, accountId, query);
        requirePlaces(workspaceId, accountId, query);
        var counts = stored(workspaceId, act, query, query.previous(false), List.of(place), true, true);
        if (counts.total() == null) return new ToolWork.Summary(null, Map.of(), List.of());
        var durations = new ArrayList<WorkDurationsDTO>();
        if (!issues && !query.placed() && !query.has("person") && !query.has("q")) {
            for (var measure : query.has("measure") ? query.all("measure") : List.of("first-review", "merge"))
                durations.add(durations(workspaceId, accountId, query.with("measure", measure), List.of()));
        }
        if (counts.groups().isEmpty()) return new ToolWork.Summary(counts.total(), Map.of(), durations);
        var open = query.open(issues);
        var active = new HashMap<String, Integer>();
        if (open != null) {
            var by = List.of(place);
            for (var row : rows.counts(workspaceId, accountId, filter(accountId, open, by), null, by)
                    .groups()) active.put(row.by().get(place), row.count());
        }
        var weeks = new HashMap<Map<String, String>, Integer>();
        var period = query.with("stage", "opened");
        if (!period.has("from")) {
            var today = LocalDate.ofInstant(counts.asOf(), ZoneOffset.UTC);
            period = period.with(
                            "from",
                            today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                                    .minusWeeks(11)
                                    .toString())
                    .with("to", today.plusDays(1).toString());
        }
        boolean opened = !query.has("stage") || "opened".equals(query.get("stage"));
        if (opened && !query.ofTeamRequests()) {
            var by = List.of(place, "week");
            for (var row : rows.counts(workspaceId, accountId, filter(accountId, period, by), null, by)
                    .groups()) weeks.put(row.by(), row.count());
        }
        var places = new TreeMap<String, ToolWork.WorkPlaceCountsDTO>();
        for (var row : counts.groups()) {
            var id = Objects.requireNonNull(row.by().get(place));
            var series = new ArrayList<ToolWork.WorkWeekDTO>();
            if (opened && !query.ofTeamRequests()) {
                for (var day = period.day("from").with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                        day.isBefore(period.day("to"));
                        day = day.plusWeeks(1)) {
                    var key = Map.of(place, id, "week", day.toString());
                    var week = period.narrowed(key);
                    series.add(new ToolWork.WorkWeekDTO(
                            week.day("from"), new WorkCountDTO(weeks.getOrDefault(key, 0), week.text(), null)));
                }
            }
            places.put(
                    id,
                    new ToolWork.WorkPlaceCountsDTO(
                            new WorkCountDTO(Objects.requireNonNull(row.count()), row.query(), row.before()),
                            open == null
                                    ? null
                                    : new WorkCountDTO(
                                            active.getOrDefault(id, 0),
                                            open.with(place, id).text(),
                                            null),
                            series,
                            row.latest()));
        }
        return new ToolWork.Summary(counts.total(), places, durations);
    }

    private void requirePlaces(long workspaceId, long accountId, WorkItemQuery query) {
        // A team without a repository is no unknown team, so the repositories are asked apart from the teams.
        var repositories = query.onlyRepositories();
        if (!teams.seen(workspaceId, accountId, query)
                || (repositories.placed() && !rows.readable(workspaceId, accountId, repositories)))
            throw new EntityNotFoundException("There is no such place, or you cannot open it.");
    }

    /** @param sort {@code -lastEventAt}, the default, or {@code openedAt} */
    public CursorPageDTO<WorkItemRowDTO> list(
            long workspaceId,
            PersonAct act,
            WorkItemQuery query,
            @Nullable String sort,
            @Nullable String cursor,
            int size) {
        requirePageSize(size);
        boolean oldestFirst = oldestFirst(sort);
        if (NARROWING.stream().noneMatch(query::has))
            throw new InvalidInputException(
                    "Name a tool, a type, a repository or project, a team or group, a status or a person, or search for words.");
        long accountId = act.requireSelf();
        var asked = types(query);
        if (query.ofActivity()) {
            if (sort != null) throw new InvalidInputException("Activity has one order: the latest first.");
            return active(workspaceId, act, query, cursor, size);
        }
        if (asked != null && asked.stream().anyMatch(type -> !type.stored())) {
            if (query.has("q")) throw new InvalidInputException("This type of work cannot be searched yet.");
            // Only its tool can say who may open a thread, a document or a board, so no stored fact filters them.
            if (asked.size() > 1
                    || !Set.of("tool", "type").containsAll(query.values().keySet()))
                throw new InvalidInputException("This type of work takes other filters only with of=activity.");
            if (sort != null) throw new InvalidInputException("This type of work has one order.");
            var type = asked.iterator().next();
            var page = admitted.list(
                    workspaceId, act, type.tool().name(), type.kind().value(), cursor, size);
            return new CursorPageDTO<>(
                    page.content().stream().map(this::unstored).toList(), page.nextCursor());
        }
        requirePersonOfRole(query, List.of());
        var after = TimeIdCursor.decode(cursor);
        var listed = rows.page(workspaceId, accountId, filter(accountId, query, List.of()), oldestFirst, after, size);
        return new CursorPageDTO<>(
                listed.content(), listed.next() == null ? null : listed.next().encode());
    }

    /** The items that a count of the same activity counts, each with its latest event. */
    private CursorPageDTO<WorkItemRowDTO> active(
            long workspaceId, PersonAct act, WorkItemQuery query, @Nullable String cursor, int size) {
        long accountId = act.requireSelf();
        var after = TimeIdCursor.decode(cursor);
        var found = inPlaces(
                workspaceId,
                accountId,
                query,
                activity.read(workspaceId, accountId, happened(accountId, query), query.start(), query.end()));
        var left = WorkActivity.latest(found.rows()).stream()
                .filter(item ->
                        after == null || WorkActivity.NEWEST.compare(item, new Latest(after.id(), after.at(), "")) > 0)
                .limit(size + 1L)
                .toList();
        var page = left.stream().limit(size).toList();
        var shown = admitted.shown(
                workspaceId, act, page.stream().map(Latest::itemId).toList());
        var stored = rows.rows(
                workspaceId,
                accountId,
                found.rows().stream()
                        .filter(row -> row.event().item().kind().isRepositoryWork() && shown.containsKey(row.itemId()))
                        .map(WorkActivity.Row::itemId)
                        .collect(Collectors.toSet()));
        var content = new ArrayList<WorkItemRowDTO>();
        for (var item : page) {
            var admittedItem = shown.get(item.itemId());
            if (admittedItem == null) continue;
            var row = Objects.requireNonNullElseGet(stored.get(item.itemId()), () -> unstored(admittedItem));
            content.add(row.withLast(item.at(), item.event()));
        }
        return new CursorPageDTO<>(
                content,
                left.size() > size
                        ? new TimeIdCursor(page.getLast().at(), page.getLast().itemId()).encode()
                        : null);
    }

    /** A thread, a document or a board with what its tool told for the list. Its tool keeps the other facts. */
    private WorkItemRowDTO unstored(AdmittedWorkItemDTO item) {
        return new WorkItemRowDTO(
                item.id(),
                types.key(item.reference().origin().provider(), item.kind()),
                item.reference(),
                null,
                List.of(),
                null,
                item.lastActivityAt(),
                item.lastActivityKind(),
                null,
                null);
    }

    public WorkCountsDTO counts(long workspaceId, PersonAct act, WorkItemQuery query, List<String> by) {
        groups(by, query.ofActivity() ? ACTIVITY_BY : COUNTED_BY);
        if (by.contains("day") && by.contains("week")) throw new InvalidInputException("Count by day or by week.");
        boolean dated = by.contains("day") || by.contains("week");
        if ((dated || by.contains("status")) && !query.has("type"))
            throw new InvalidInputException("Name a type to count by status, day or week.");
        // Different types are different things, so no number adds them up.
        boolean one = query.all("type").size() == 1;
        boolean counted = one || by.contains("type");
        // A day or a week has no equal one inside the period before.
        var earlier = dated ? null : query.previous(by.contains("stage"));
        return query.ofActivity()
                ? happened(workspaceId, act, query, earlier, by, one, counted)
                : stored(workspaceId, act, query, earlier, by, one, counted);
    }

    private WorkCountsDTO happened(
            long workspaceId,
            PersonAct act,
            WorkItemQuery query,
            @Nullable WorkItemQuery earlier,
            List<String> by,
            boolean one,
            boolean counted) {
        long accountId = act.requireSelf();
        var now = clock.instant();
        var found = inPlaces(
                workspaceId,
                accountId,
                query,
                activity.read(
                        workspaceId,
                        accountId,
                        happened(accountId, query),
                        (earlier == null ? query : earlier).start(),
                        query.end()));
        var start = query.day("from");
        var asking = persons(accountId, query);
        // Of a person whom this reader cannot see, not even that there is no work is told.
        boolean named = asking == null || !found.rows().isEmpty() || seen(workspaceId, accountId, asking);
        boolean dated = by.contains("day") || by.contains("week");
        // Without a number, a group that only the period before has says nothing.
        var all = WorkActivity.groups(found.rows(), by, start, query.day("to"), earlier != null).stream()
                .filter(group -> counted || group.count() > 0)
                // The reader first; the sort keeps the order of the others.
                .sorted(Comparator.comparing(group -> viewer(accountId, group.by()) == null))
                .toList();
        var groups = by.isEmpty()
                ? List.<WorkActivity.Group>of()
                : all.stream().limit(WorkItemRowRepository.GROUPS).toList();
        var visible = new HashSet<Origin>();
        var answered = new HashSet<IntegrationKind>();
        var incomplete = new HashSet<Origin>();
        var asked = happened(accountId, query).types();
        sources.visible(workspaceId, accountId).forEach((tool, origins) -> {
            boolean covered = activity.covers(tool);
            if (covered) answered.add(tool);
            for (var origin : origins)
                if (origin instanceof ProviderReference.Visible connection) {
                    visible.add(connection.origin());
                    if (!covered
                            && (asked == null
                                    || asked.stream()
                                            .anyMatch(type -> type.tool().equals(tool))))
                        incomplete.add(connection.origin());
                }
        });
        for (var origin : found.incomplete()) {
            // A tool that the reader has no account in has no gap for them: they can read none of it.
            if (!visible.contains(origin)) continue;
            incomplete.add(origin);
            answered.remove(IntegrationKind.fromName(origin.provider()));
        }
        // Zero says that the reader may read such work and there is none. Without that it is not known.
        var known = new HashMap<String, Boolean>();
        Predicate<String> knows = key -> known.computeIfAbsent(key, ignored -> {
            var type = types.require(key);
            return answered.contains(type.tool()) && offers(workspaceId, accountId, type, query);
        });
        var compared = new HashMap<IntegrationKind, Boolean>();
        var since = (earlier == null ? query : earlier).start();
        Predicate<String> compares = key -> compared.computeIfAbsent(
                types.require(key).tool(),
                tool -> activity.historySince(workspaceId, accountId, tool, since) == History.COMPLETE);
        var shown = admitted.shown(
                workspaceId,
                act,
                groups.stream()
                        .flatMap(group -> group.latest().stream())
                        .map(Latest::itemId)
                        .collect(Collectors.toSet()));
        var split = found.rows().stream()
                .collect(Collectors.partitioningBy(row -> row.event().day().isBefore(start)));
        return new WorkCountsDTO(
                now,
                start,
                query.day("to"),
                one && named && knows.test(query.all("type").getFirst())
                        ? new WorkCountDTO(
                                WorkActivity.items(Objects.requireNonNull(split.get(false))),
                                query.text(),
                                earlier == null
                                                || !compares.test(
                                                        query.all("type").getFirst())
                                        ? null
                                        : new WorkCountBeforeDTO(
                                                WorkActivity.items(Objects.requireNonNull(split.get(true))),
                                                earlier.text()))
                        : null,
                groups.stream()
                        .map(group -> {
                            var type = Objects.requireNonNullElseGet(
                                    group.by().get("type"),
                                    () -> counted ? query.all("type").getFirst() : "");
                            boolean numbered = counted && knows.test(type);
                            return new WorkCountGroupDTO(
                                    group.by(),
                                    query.narrowed(group.by()).text(),
                                    numbered ? group.count() : null,
                                    !numbered || earlier == null || group.before() == null || !compares.test(type)
                                            ? null
                                            : new WorkCountBeforeDTO(
                                                    group.before(),
                                                    earlier.narrowed(group.by()).text()),
                                    group.at(),
                                    numbered && !dated ? group.weeks() : null,
                                    numbered && !dated ? group.days() : null,
                                    null,
                                    latest(shown, group.latest(), Latest::itemId, Latest::at, Latest::event),
                                    group.automated() ? true : null,
                                    viewer(accountId, group.by()),
                                    group.person());
                        })
                        .toList(),
                !by.isEmpty() && all.size() > groups.size(),
                by.isEmpty() || all.size() == groups.size() ? null : all.size() - groups.size(),
                IncompleteToolDTO.of(incomplete, visible));
    }

    private WorkCountsDTO stored(
            long workspaceId,
            PersonAct act,
            WorkItemQuery query,
            @Nullable WorkItemQuery earlier,
            List<String> by,
            boolean one,
            boolean counted) {
        long accountId = act.requireSelf();
        requirePersonOfRole(query, by);
        if (by.contains("stage") && (by.size() > 1 || query.has("stage")))
            throw new InvalidInputException("Count by stage alone, without a stage in the filter.");
        if (by.contains("person") && query.has("person"))
            throw new InvalidInputException("Count by person without a person in the filter.");
        if ((by.contains("day") || by.contains("week"))
                && (!Set.of("opened", "merged").contains(String.valueOf(query.get("stage"))) || !query.has("from")))
            throw new InvalidInputException("Count by day or week with stage=opened or stage=merged, from and to.");
        var now = clock.instant();
        boolean staged = by.contains("stage");
        var filter = filter(accountId, query, by);
        var found = rows.counts(
                workspaceId, accountId, filter, earlier == null ? null : filter(accountId, earlier, by), by);
        // Each stage has its own times. All of them together are the latest changes, which an earlier period lacks.
        boolean known = !staged || !query.has("from") || query.end().isAfter(now);
        // Of a person whom this reader cannot see, not even that there is no work is told.
        boolean named = filter.persons() == null
                || (found.total() != null && found.total() > 0)
                || (found.before() != null && found.before() > 0)
                || seen(workspaceId, accountId, filter.persons());
        var shown = admitted.shown(
                workspaceId,
                act,
                found.groups().stream()
                        .flatMap(group -> group.latest().stream())
                        .map(WorkItemRowRepository.Latest::itemId)
                        .collect(Collectors.toSet()));
        return new WorkCountsDTO(
                now,
                query.has("from") ? query.day("from") : null,
                query.has("to") ? query.day("to") : null,
                found.total() == null || !one || !known || !named
                        ? null
                        : new WorkCountDTO(
                                found.total(),
                                query.text(),
                                earlier == null || staged || found.before() == null
                                        ? null
                                        : new WorkCountBeforeDTO(found.before(), earlier.text())),
                found.groups().stream()
                        .map(group -> {
                            var value = named(group.by());
                            return new WorkCountGroupDTO(
                                    value,
                                    query.narrowed(value).text(),
                                    counted && named ? group.count() : null,
                                    !counted || !named || earlier == null || group.before() == null
                                            ? null
                                            : new WorkCountBeforeDTO(
                                                    group.before(),
                                                    earlier.narrowed(value).text()),
                                    group.latest().isEmpty()
                                            ? null
                                            : group.latest().getFirst().at(),
                                    null,
                                    null,
                                    // How long the work of one person waits is no number to show (ADR 0202 rule 3).
                                    query.has("person") || query.has("team") || query.has("q") ? null : group.oldest(),
                                    latest(
                                            shown,
                                            group.latest(),
                                            WorkItemRowRepository.Latest::itemId,
                                            WorkItemRowRepository.Latest::at,
                                            ignored -> null),
                                    group.automated() ? true : null,
                                    viewer(accountId, group.by()),
                                    group.person());
                        })
                        .toList(),
                found.more(),
                null,
                List.of());
    }

    private static @Nullable Boolean viewer(long accountId, Map<String, String> by) {
        return PersonKeys.ofMember(accountId).equals(by.get("person")) ? true : null;
    }

    private <T> List<WorkLatestDTO> latest(
            Map<Long, AdmittedWorkItemDTO> shown,
            List<T> items,
            Function<T, Long> id,
            Function<T, Instant> at,
            Function<T, @Nullable String> event) {
        return items.stream()
                .flatMap(item -> {
                    var found = shown.get(id.apply(item));
                    return found == null
                            ? Stream.empty()
                            : Stream.of(new WorkLatestDTO(
                                    found.id(),
                                    types.key(found.reference().origin().provider(), found.kind()),
                                    found.reference(),
                                    at.apply(item),
                                    event.apply(item)));
                })
                .toList();
    }

    public WorkDurationsDTO durations(long workspaceId, long accountId, WorkItemQuery query, List<String> by) {
        if (query.ofActivity()) throw new InvalidInputException("Durations are of stored work. Leave out of.");
        if (!query.has("measure")) throw new InvalidInputException("Choose a measure: first-review or merge.");
        // ADR 0202 rule 3: no time of one person's work.
        // A search can be the name of a person.
        if (query.has("person") || query.has("role") || query.has("q"))
            throw new InvalidInputException("Durations are not shown for one person.");
        // One person can do all the work of a repository, and a team can be one person.
        if (query.placed())
            throw new InvalidInputException("Durations are not shown for one repository, project, team or group.");
        groups(by, MEASURED_BY);
        var now = clock.instant();
        var measured = rows.durations(workspaceId, accountId, filter(accountId, query, by), by);
        return new WorkDurationsDTO(
                now,
                Objects.requireNonNull(query.get("measure")),
                measured.stream()
                        .map(group -> {
                            var value = named(group.by());
                            return new WorkDurationGroupDTO(
                                    value,
                                    group.median(),
                                    group.lower() == null || group.upper() == null
                                            ? null
                                            : new WorkQuartilesDTO(group.lower(), group.upper()),
                                    new WorkCountDTO(
                                            group.count(), query.narrowed(value).text(), null));
                        })
                        .toList());
    }

    private static void groups(List<String> by, Set<String> allowed) {
        if (by.size() > 2 || new HashSet<>(by).size() != by.size() || !allowed.containsAll(by))
            throw new InvalidInputException(
                    "Choose one or two of " + allowed.stream().sorted().collect(Collectors.joining(", ")) + " for by.");
    }

    private static void requirePersonOfRole(WorkItemQuery query, List<String> by) {
        if (query.has("role") && !query.has("person") && !by.contains("person"))
            throw new InvalidInputException("Name the person of the role.");
    }

    /** The values of a group with the key of its type instead of the stored code. */
    private Map<String, String> named(Map<String, String> by) {
        var code = by.get("type");
        if (code == null) return by;
        var value = new TreeMap<>(by);
        value.put("type", types.key(code));
        return value;
    }

    /** The history of a tool since the asked period, or since the equal one before. */
    public History history(
            long workspaceId, long accountId, IntegrationKind tool, WorkItemQuery query, boolean before) {
        var earlier = before ? query.previous(false) : query;
        return activity.historySince(
                workspaceId, accountId, tool, Objects.requireNonNull(earlier).start());
    }

    private @Nullable Set<WorkTypes.Type> types(WorkItemQuery query) {
        if (!query.has("tool") && !query.has("type")) return null;
        var asked = query.all("type").stream().map(types::require).collect(Collectors.toSet());
        if (!query.has("tool")) return asked;
        var ofTools = query.all("tool").stream()
                .flatMap(tool -> types.ofTool(tool).stream())
                .collect(Collectors.toSet());
        if (!query.has("type")) return ofTools;
        asked.retainAll(ofTools);
        if (asked.isEmpty()) throw new InvalidInputException("This tool does not have this type of work.");
        return asked;
    }

    private WorkActivity.Filter happened(long accountId, WorkItemQuery query) {
        var asked = types(query);
        // A thread, a document and a board are in no repository, so their tools are not asked.
        if (query.placed())
            asked = (asked == null ? types.stored() : asked)
                    .stream().filter(WorkTypes.Type::stored).collect(Collectors.toSet());
        var event = query.get("event");
        return new WorkActivity.Filter(
                asked, persons(accountId, query), event == null ? null : types.requireMeasure(event));
    }

    /** What happened in the places of the question. The tools answered only with work that the reader may open. */
    private WorkActivity.Found inPlaces(
            long workspaceId, long accountId, WorkItemQuery query, WorkActivity.Found found) {
        if (!query.placed() || found.rows().isEmpty()) return found;
        var placed = rows.placed(
                workspaceId,
                accountId,
                query,
                found.rows().stream().map(WorkActivity.Row::itemId).collect(Collectors.toSet()));
        return new WorkActivity.Found(
                found.rows().stream()
                        .filter(row -> placed.holds(row.itemId(), row.person()))
                        .toList(),
                found.incomplete());
    }

    private static @Nullable Set<String> persons(long accountId, WorkItemQuery query) {
        if (!query.has("person")) return null;
        return query.all("person").stream()
                .map(key -> key.equals("me") ? PersonKeys.ofMember(accountId) : key)
                .collect(Collectors.toSet());
    }

    /**
     * The stored work that a question selects. It refuses a question that stored work cannot answer.
     *
     * @param by the groups of the answer; each stage has stored times of its own
     */
    private Filter filter(long accountId, WorkItemQuery query, List<String> by) {
        var asked = types(query);
        if (asked != null && asked.stream().anyMatch(type -> !type.stored()))
            throw new InvalidInputException("This type of work can be counted only with of=activity.");
        if (asked != null
                && (query.changesOnly() || by.contains("stage"))
                && asked.stream().noneMatch(type -> type.kind().isChange()))
            throw new InvalidInputException(
                    "Only a pull request or a merge request has such a status, stage, role or measure.");
        if (query.has("from")
                && !query.has("stage")
                && !by.contains("stage")
                && !query.end().isAfter(clock.instant()))
            throw new InvalidInputException(
                    "Only the latest change of an item is stored. Ask for an earlier period with of=activity.");
        if (query.ofTeamRequests()
                && (!Set.of(PersonKeys.ofMember(accountId)).equals(persons(accountId, query))
                        || query.has("stage")
                        || query.has("measure")
                        || by.contains("stage")
                        || by.contains("person")))
            throw new InvalidInputException(
                    "Requests to your teams take only person=me, and no stage, measure or count by person.");
        return new Filter(
                query,
                asked == null ? null : asked.stream().map(WorkTypes.Type::code).collect(Collectors.toSet()),
                persons(accountId, query),
                null,
                null,
                null,
                query.has("from") ? query.start() : null,
                query.has("from") ? query.end() : null,
                query.has("person") || query.has("team") || query.has("q") || by.contains("person"),
                query.changesOnly() || by.contains("stage"));
    }

    /** Whether zero can be said of this type: the reader may read such work in the places of the question. */
    public boolean offers(long workspaceId, long accountId, WorkTypes.Type type, WorkItemQuery query) {
        return type.stored() ? rows.offered(workspaceId, accountId, type.code(), query) : !query.placed();
    }

    /** A person of the question whom this reader cannot see answers like one who is not there. */
    public void requireSeen(long workspaceId, long accountId, WorkItemQuery query) {
        var asked = persons(accountId, query);
        if (asked == null || asked.contains(PersonKeys.ofMember(accountId))) return;
        if (!seen(workspaceId, accountId, asked))
            throw new EntityNotFoundException("Person", String.join(",", query.all("person")));
    }

    /** Whether the reader may see one of these people. For the others an answer without work is not zero. */
    private boolean seen(long workspaceId, long accountId, Set<String> asked) {
        return asked.stream().anyMatch(key -> people.known(workspaceId, accountId, key));
    }
}
