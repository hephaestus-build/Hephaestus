package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemListRepository.Filter;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemListRepository.Position;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountDTO.WorkCountBeforeDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountsDTO.WorkCountGroupDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkDurationsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkDurationsDTO.WorkDurationGroupDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkDurationsDTO.WorkQuartilesDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemRowDTO;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.work.people.PeopleService;
import de.tum.cit.aet.hephaestus.work.people.PersonKeys;
import de.tum.cit.aet.hephaestus.work.people.WorkPlaces;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The list of work, its counts and its durations for one reader. All three resolve a {@link WorkItemQuery} the same
 * way and read it through {@link WorkItemListRepository}. The places of a reader can ask a tool, so no transaction
 * is open here.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class WorkReads {
    private static final int MAX_SIZE = 50;
    private static final Set<String> COUNTED_BY =
            Set.of("person", "place", "tool", "kind", "state", "stage", "lane", "day", "week");
    private static final Set<String> MEASURED_BY = Set.of("place", "tool", "kind");
    private static final Set<String> REPOSITORY_TOOLS = Set.of("GITHUB", "GITLAB");

    private final WorkItemListRepository rows;
    private final AdmittedWorkService admitted;
    private final WorkPlaces places;
    private final PeopleService people;
    private final SystemSecrets secrets;
    private final Clock clock;

    /** @param sort {@code -lastEventAt}, the default, or {@code openedAt} */
    public CursorPageDTO<WorkItemRowDTO> list(
            long workspaceId,
            PersonAct act,
            WorkItemQuery query,
            @Nullable String sort,
            @Nullable String cursor,
            int size) {
        if (size < 1 || size > MAX_SIZE) throw new InvalidInputException("Choose a page size from 1 to 50.");
        if (sort != null && !Set.of("-lastEventAt", "openedAt").contains(sort))
            throw new InvalidInputException("Sort by -lastEventAt or by openedAt.");
        boolean oldestFirst = "openedAt".equals(sort);
        var now = clock.instant();
        if (!query.codeHost()) {
            if (sort != null) throw new InvalidInputException("Threads, documents and boards have one order.");
            var page = admitted.list(workspaceId, act, query.get("tool"), query.get("kind"), cursor, size);
            return new CursorPageDTO<>(
                    page.content().stream().map(WorkReads::unstored).toList(), page.nextCursor());
        }
        long accountId = act.requireSelf();
        requirePersonOfRole(query, List.of());
        var after = cursor == null ? null : position(workspaceId, accountId, query, oldestFirst, cursor);
        var listed =
                rows.page(workspaceId, accountId, filter(workspaceId, accountId, query, now), oldestFirst, after, size);
        return new CursorPageDTO<>(
                listed.content(),
                listed.next() == null ? null : cursor(workspaceId, accountId, query, oldestFirst, listed.next()));
    }

    /** A thread, a document or a board with what its tool told for the list. Its tool keeps the other facts. */
    private static WorkItemRowDTO unstored(AdmittedWorkItemDTO item) {
        return new WorkItemRowDTO(
                item.id(),
                item.kind(),
                item.reference().origin().provider(),
                item.reference(),
                null,
                null,
                null,
                List.of(),
                null,
                null,
                null,
                null,
                List.of(),
                null,
                null,
                null,
                item.lastActivityAt(),
                item.lastActivityKind(),
                null);
    }

    public WorkCountsDTO counts(long workspaceId, long accountId, WorkItemQuery asked, List<String> by) {
        countable(asked);
        groups(by, COUNTED_BY);
        if (by.contains("lane") && asked.has("lane") && !"open".equals(asked.get("lane")))
            throw new InvalidInputException("Count by lane without a lane in the filter.");
        // Only an open pull or merge request has a lane, so the lanes add up to the total of the same answer.
        var query = by.contains("lane") ? asked.with("lane", "open") : asked;
        requirePersonOfRole(query, by);
        if (by.contains("stage")
                && (by.size() > 1 || query.has("stage") || WorkItemQuery.ISSUE.equals(query.get("kind"))))
            throw new InvalidInputException("Count by stage alone, without a stage and for pull or merge requests.");
        if (by.contains("person") && query.has("person"))
            throw new InvalidInputException("Count by person without a person in the filter.");
        if (by.contains("person") && query.has("olderThan"))
            throw new InvalidInputException("The age of a review request is not counted by person.");
        if (by.contains("day") && by.contains("week")) throw new InvalidInputException("Count by day or by week.");
        if ((by.contains("day") || by.contains("week"))
                && (!Set.of("opened", "merged").contains(String.valueOf(query.get("stage"))) || !query.has("to")))
            throw new InvalidInputException("Count by day or week with stage=opened or stage=merged, from and to.");
        var now = clock.instant();
        var filter = filter(workspaceId, accountId, query, now);
        var earlier = previous(query);
        var counted = rows.counts(
                workspaceId,
                accountId,
                filter,
                earlier == null ? null : filter(workspaceId, accountId, earlier, now),
                by);
        var before = earlier == null || counted.before() == null
                ? null
                : new WorkCountBeforeDTO(counted.before(), earlier.text());
        return new WorkCountsDTO(
                now,
                query.has("to") ? query.day("from") : null,
                query.has("to") ? query.day("to") : null,
                counted.total() == null ? null : new WorkCountDTO(counted.total(), query.text(), before),
                counted.groups().stream()
                        .map(group -> new WorkCountGroupDTO(
                                group.by(),
                                new WorkCountDTO(
                                        group.count(),
                                        narrowed(query, group.by()).text(),
                                        earlier == null || group.before() == null
                                                ? null
                                                : new WorkCountBeforeDTO(
                                                        group.before(),
                                                        narrowed(earlier, group.by())
                                                                .text())),
                                group.oldest(),
                                group.latest()))
                        .toList());
    }

    public WorkDurationsDTO durations(long workspaceId, long accountId, WorkItemQuery query, List<String> by) {
        countable(query);
        if (!query.has("measure")) throw new InvalidInputException("Choose a measure: first-review or merge.");
        // ADR 0202 rule 3: no time of one person's work.
        if (query.has("person") || query.has("role") || query.has("waitsFor"))
            throw new InvalidInputException("Durations are not shown for one person.");
        groups(by, MEASURED_BY);
        var now = clock.instant();
        var measured = rows.durations(workspaceId, accountId, filter(workspaceId, accountId, query, now), by);
        return new WorkDurationsDTO(
                now,
                Objects.requireNonNull(query.get("measure")),
                measured.stream()
                        .map(group -> new WorkDurationGroupDTO(
                                group.by(),
                                group.median(),
                                group.lower() == null || group.upper() == null
                                        ? null
                                        : new WorkQuartilesDTO(group.lower(), group.upper()),
                                new WorkCountDTO(
                                        group.count(),
                                        narrowed(query, group.by()).text(),
                                        null)))
                        .toList());
    }

    private static void countable(WorkItemQuery query) {
        if (!query.codeHost())
            throw new InvalidInputException("Only pull requests, merge requests and issues can be counted.");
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

    /** The question of one group: the list takes it and gives exactly the counted items. */
    private static WorkItemQuery narrowed(WorkItemQuery query, Map<String, String> by) {
        var result = query;
        for (var entry : by.entrySet()) {
            switch (entry.getKey()) {
                case "day" -> {
                    var day = LocalDate.parse(entry.getValue());
                    result = result.with("from", day.toString())
                            .with("to", day.plusDays(1).toString());
                }
                case "week" -> {
                    // The period can begin or end inside the week.
                    var monday = LocalDate.parse(entry.getValue());
                    var from = query.day("from");
                    var to = query.day("to");
                    result = result.with("from", (monday.isBefore(from) ? from : monday).toString())
                            .with("to", (monday.plusDays(7).isAfter(to) ? to : monday.plusDays(7)).toString());
                }
                case "person" ->
                    result = result.with("person", entry.getValue())
                            .with("role", Objects.requireNonNullElse(query.get("role"), "author"));
                default -> result = result.with(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    /** The period of equal length before a period of days; null for no period. */
    private static @Nullable WorkItemQuery previous(WorkItemQuery query) {
        if (!query.has("to")) return null;
        var from = query.day("from");
        long days = ChronoUnit.DAYS.between(from, query.day("to"));
        return query.with("from", from.minusDays(days).toString()).with("to", from.toString());
    }

    private Filter filter(long workspaceId, long accountId, WorkItemQuery query, Instant now) {
        Set<String> within = query.has("place")
                ? WorkPlaces.within(places.seen(workspaceId, accountId).all(), query.get("place"))
                : null;
        Instant from = null;
        Instant to = null;
        if (query.has("from")) {
            from = query.day("from").atStartOfDay(ZoneOffset.UTC).toInstant();
            to = query.day("to").atStartOfDay(ZoneOffset.UTC).toInstant();
        }
        return new Filter(
                query,
                within,
                users(workspaceId, accountId, query.get("person")),
                users(workspaceId, accountId, query.get("waitsFor")),
                from,
                to,
                now);
    }

    /** The stored repository accounts of a person; empty if the reader may not see the person. Null for no key. */
    private @Nullable Set<Long> users(long workspaceId, long accountId, @Nullable String key) {
        if (key == null) return null;
        String person = key.equals("me") ? PersonKeys.ofMember(accountId) : key;
        return people.accounts(workspaceId, accountId, person).stream()
                .filter(account -> REPOSITORY_TOOLS.contains(account.origin().provider())
                        // An account that no sync has stored yet has no number and no work.
                        && account.id().matches("[0-9]{1,18}"))
                .map(account -> Long.valueOf(account.id()))
                .collect(Collectors.toSet());
    }

    private String cursor(
            long workspaceId, long accountId, WorkItemQuery query, boolean oldestFirst, Position position) {
        // The database keeps microseconds.
        String place = ChronoUnit.MICROS.between(Instant.EPOCH, position.at()) + "-" + position.id();
        return place + "." + mac(workspaceId, accountId, query, oldestFirst, place);
    }

    private String mac(long workspaceId, long accountId, WorkItemQuery query, boolean oldestFirst, String place) {
        return secrets.mac(
                "work-item-query",
                workspaceId + ":" + accountId + ":" + place + ":" + oldestFirst + ":" + query.text());
    }

    /** A cursor belongs to one reader, one question and one order. */
    private Position position(
            long workspaceId, long accountId, WorkItemQuery query, boolean oldestFirst, String cursor) {
        if (cursor.matches("[0-9]{1,18}-[1-9][0-9]{0,18}[.][0-9a-f]{64}")) {
            String place = cursor.substring(0, cursor.indexOf('.'));
            if (MessageDigest.isEqual(
                    cursor.getBytes(StandardCharsets.US_ASCII),
                    (place + "." + mac(workspaceId, accountId, query, oldestFirst, place))
                            .getBytes(StandardCharsets.US_ASCII))) {
                int cut = place.indexOf('-');
                return new Position(
                        Instant.EPOCH.plus(Long.parseLong(place.substring(0, cut)), ChronoUnit.MICROS),
                        Long.parseLong(place.substring(cut + 1)));
            }
        }
        throw new InvalidInputException("Reload the work list and try again.");
    }
}
