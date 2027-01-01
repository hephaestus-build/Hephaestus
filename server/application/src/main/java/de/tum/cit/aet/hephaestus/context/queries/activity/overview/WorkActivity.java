package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader.Event;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader.History;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO.PersonRefDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonKeys;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What happened in all tools, as one reader may see it. Each tool answers once with events that all have one form, and
 * this class groups them without knowing the tool. A tool can ask its provider, so no transaction is open here.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class WorkActivity {
    private final List<WorkActivityReader> readers;
    private final PersonKeys keys;
    private final WorkTypes types;

    /**
     * A question with its keys resolved for one reader. A null part narrows nothing.
     *
     * @param people keys of people
     * @param measure the count that the activity belongs to
     */
    record Filter(
            @Nullable Set<WorkTypes.Type> types,
            @Nullable Set<String> people,
            @Nullable String measure) {}

    /**
     * @param measure the count that the activity belongs to
     * @param person null if the tool does not say who did it
     */
    record Row(
            Event event,
            String type,
            String measure,
            @Nullable String person) {
        long itemId() {
            return event.item().itemId();
        }

        @Nullable
        String value(String key) {
            return switch (key) {
                case "type" -> type;
                case "person" -> person;
                case "event" -> measure;
                case "day" -> event.day().toString();
                case "week" -> monday(event.day()).toString();
                default -> throw new IllegalArgumentException("Activity has no " + key);
            };
        }
    }

    /** @param incomplete the connections that could not prove the access to all their work */
    record Found(List<Row> rows, Set<Origin> incomplete) {}

    /** The latest event of one item. */
    record Latest(long itemId, Instant at, String event) {}

    /**
     * @param before null if the period before was not asked
     * @param at the latest event, of the period before if the asked one has none
     * @param weeks the items of each week of the asked period. An item that was active in two weeks is in both
     * @param days the same for each day
     */
    record Group(
            Map<String, String> by,
            int count,
            @Nullable Integer before,
            Instant at,
            List<Integer> weeks,
            List<Integer> days,
            List<Latest> latest,
            boolean automated,
            @Nullable PersonRefDTO person) {}

    static final Comparator<Latest> NEWEST =
            Comparator.comparing(Latest::at).thenComparingLong(Latest::itemId).reversed();

    /** Whether the activity of this tool can be read. If not, an answer about it is incomplete and never zero. */
    public boolean covers(IntegrationKind tool) {
        return readers.stream().anyMatch(reader -> reader.covers(tool));
    }

    /** One reader covers a tool. */
    public History historySince(long workspaceId, long accountId, IntegrationKind tool, Instant from) {
        return readers.stream()
                .filter(reader -> reader.covers(tool))
                .findFirst()
                .map(reader -> reader.historySince(workspaceId, accountId, from))
                .orElse(History.UNKNOWN);
    }

    public Found read(long workspaceId, long accountId, Filter filter, Instant from, Instant to) {
        var events = new ArrayList<Event>();
        var incomplete = new HashSet<Origin>();
        for (var reader : readers) {
            var asked = filter.types();
            if (asked != null && asked.stream().noneMatch(type -> reader.covers(type.tool()))) continue;
            var found = reader.activity(workspaceId, accountId, from, to);
            events.addAll(found.events());
            incomplete.addAll(found.incomplete());
        }
        var standing = keys.standing(
                workspaceId,
                events.stream()
                        .flatMap(event -> Stream.ofNullable(event.actor()))
                        .toList(),
                accountId);
        var codes = filter.types() == null
                ? null
                : filter.types().stream().map(WorkTypes.Type::code).collect(Collectors.toSet());
        var rows = new ArrayList<Row>();
        for (var event : events) {
            Person actor = event.actor();
            var person = actor == null ? null : standing.key(actor);
            // Nothing shows what a hidden person did, and an event without a name would.
            if (actor != null && person == null) continue;
            var code = event.origin().provider() + ":" + event.item().kind().value();
            if ((codes != null && !codes.contains(code))
                    || (filter.people() != null && !filter.people().contains(person))) continue;
            var measure = types.measure(event.origin().provider(), event.kind());
            if (filter.measure() != null && !filter.measure().equals(measure)) continue;
            rows.add(new Row(event, types.key(code), measure, person));
        }
        return new Found(rows, incomplete);
    }

    private static LocalDate monday(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** One number for each week from Monday that has a day of the period, also for a week without work. */
    private static List<Integer> weeks(List<Row> rows, LocalDate start, LocalDate end) {
        var byWeek = rows.stream()
                .collect(Collectors.groupingBy(row -> monday(row.event().day())));
        return monday(start)
                .datesUntil(end, Period.ofWeeks(1))
                .map(week -> items(byWeek.getOrDefault(week, List.of())))
                .toList();
    }

    private static List<Integer> days(List<Row> rows, LocalDate start, LocalDate end) {
        var byDay =
                rows.stream().collect(Collectors.groupingBy(row -> row.event().day()));
        return start.datesUntil(end)
                .map(day -> items(byDay.getOrDefault(day, List.of())))
                .toList();
    }

    /** The rows are of one person, so the same account names them in each answer. */
    private static @Nullable PersonRefDTO person(@Nullable String key, List<Row> rows) {
        if (key == null) return null;
        return rows.stream()
                .map(row -> Objects.requireNonNull(row.event().actor()))
                .min(Comparator.comparing(Person::key))
                .map(account -> WorkItemPeople.ref(key, account))
                .orElseThrow();
    }

    static int items(List<Row> rows) {
        return Math.toIntExact(rows.stream().mapToLong(Row::itemId).distinct().count());
    }

    /** Each item once with its latest event, latest first. */
    static List<Latest> latest(List<Row> rows) {
        var byItem = new HashMap<Long, Latest>();
        for (var row : rows)
            byItem.merge(
                    row.itemId(),
                    new Latest(row.itemId(), row.event().at(), row.event().kind()),
                    (left, right) -> NEWEST.compare(left, right) <= 0 ? left : right);
        return byItem.values().stream().sorted(NEWEST).toList();
    }

    /**
     * The groups with the latest event first. A group that has events only in the period before is there with zero: that
     * something went quiet is an answer.
     *
     * @param start the first day of the asked period; earlier rows are of the period before
     * @param end the day after its last day
     */
    static List<Group> groups(List<Row> rows, List<String> by, LocalDate start, LocalDate end, boolean compared) {
        var grouped = new LinkedHashMap<Map<String, String>, List<Row>>();
        for (var row : rows) {
            var value = new TreeMap<String, String>();
            for (var key : by) {
                var cell = row.value(key);
                if (cell != null) value.put(key, cell);
            }
            // An event that names no person is in no person's group.
            if (value.size() == by.size())
                grouped.computeIfAbsent(value, ignored -> new ArrayList<>()).add(row);
        }
        return grouped.entrySet().stream()
                .map(entry -> {
                    var split = entry.getValue().stream()
                            .collect(Collectors.partitioningBy(
                                    row -> row.event().day().isBefore(start)));
                    var current = Objects.requireNonNull(split.get(false));
                    var latest = latest(current);
                    return new Group(
                            entry.getKey(),
                            latest.size(),
                            compared ? items(Objects.requireNonNull(split.get(true))) : null,
                            entry.getValue().stream()
                                    .map(row -> row.event().at())
                                    .max(Comparator.naturalOrder())
                                    .orElseThrow(),
                            weeks(current, start, end),
                            days(current, start, end),
                            latest.stream().limit(WorkItemRowRepository.LATEST).toList(),
                            by.contains("person")
                                    && entry.getValue().stream()
                                            .map(row -> row.event().actor())
                                            .allMatch(actor -> actor != null && actor.automated()),
                            person(entry.getKey().get("person"), entry.getValue()));
                })
                .sorted(Comparator.comparing(Group::at)
                        .reversed()
                        .thenComparing(group -> group.by().toString()))
                .toList();
    }
}
