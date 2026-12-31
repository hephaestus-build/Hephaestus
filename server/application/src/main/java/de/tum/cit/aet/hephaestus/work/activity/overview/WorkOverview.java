package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountsDTO.WorkCountGroupDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkOverviewDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkOverviewDTO.Bucket;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkOverviewDTO.Missing;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkOverviewDTO.WorkOverviewBucketDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkOverviewDTO.WorkOverviewCountDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkOverviewDTO.WorkOverviewOpenDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkOverviewDTO.WorkOverviewStatusDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkOverviewDTO.WorkOverviewToolDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkActivityReader.History;
import de.tum.cit.aet.hephaestus.work.workspace.MemberWorkSources;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Period;
import java.time.temporal.TemporalAdjusters;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The first look at the work of all tools. Every number and every row comes from {@link WorkReads}, so the overview has
 * no access rule of its own, and the query beside a number lists what the number counts.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class WorkOverview {
    private static final Set<String> KEYS = Set.of("tool", "person", "from", "to");
    /** Work that is not finished. Each open item has exactly one of these. */
    private static final List<String> OPEN = List.of("changes", "draft", "failed", "merge", "open", "review");
    /** A longer period has too many days to draw, so it is counted by week. */
    private static final int DAYS = 92;

    private final WorkReads reads;
    private final WorkTypes types;
    private final WorkActivity activity;
    private final MemberWorkSources sources;
    private final Clock clock;

    public WorkOverviewDTO read(long workspaceId, PersonAct act, Map<String, List<String>> parameters, int size) {
        WorkReads.requirePageSize(size);
        var asked = new TreeMap<>(parameters);
        asked.remove("size");
        if (!KEYS.containsAll(asked.keySet()))
            throw new InvalidInputException("The overview takes only the filters from, person, to, tool.");
        asked.put("of", List.of(WorkItemQuery.ACTIVITY));
        var given = WorkItemQuery.parse(asked, Set.of());
        // An unknown tool is refused, and not answered as a tool without work.
        given.all("tool").forEach(types::ofTool);
        long accountId = act.requireSelf();
        reads.requireSeen(workspaceId, accountId, given);
        var visible = sources.visible(workspaceId, accountId);
        var tools = visible.keySet().stream()
                .filter(tool -> !given.has("tool") || given.all("tool").contains(tool.path()))
                .sorted()
                .toList();
        var values = new TreeMap<>(given.values());
        values.put("tool", tools.stream().map(IntegrationKind::path).sorted().toList());
        var query = new WorkItemQuery(values);
        if (tools.isEmpty())
            return new WorkOverviewDTO(
                    clock.instant(),
                    query.day("from"),
                    query.day("to"),
                    List.of(),
                    query.text(),
                    new CursorPageDTO<>(List.of(), null));
        // One read of each tool answers for all its counts.
        var counts = reads.counts(workspaceId, act, query, List.of("event", "type"));
        var groups = new HashMap<String, WorkCountGroupDTO>();
        for (var group : counts.groups())
            groups.put(group.by().get("type") + " " + group.by().get("event"), group);
        return new WorkOverviewDTO(
                counts.asOf(),
                query.day("from"),
                query.day("to"),
                tools.stream()
                        .map(tool -> {
                            boolean complete = visible.getOrDefault(tool, List.of()).stream()
                                    .noneMatch(origin -> origin instanceof ProviderReference.Visible connection
                                            && counts.incomplete()
                                                    .contains(WorkActivity.connection(connection.origin())));
                            boolean compared =
                                    reads.history(workspaceId, accountId, tool, query, true) == History.COMPLETE;
                            var offered = new HashMap<WorkTypes.Type, Boolean>();
                            return new WorkOverviewToolDTO(
                                    tool,
                                    complete,
                                    switch (reads.history(workspaceId, accountId, tool, query, false)) {
                                        case COMPLETE -> true;
                                        case PARTIAL -> false;
                                        case UNKNOWN -> null;
                                    },
                                    types.counted(tool).stream()
                                            .map(counted -> count(
                                                    query,
                                                    counted,
                                                    groups.get(types.key(counted.type()
                                                                    .code()) + " " + counted.measure()),
                                                    !activity.covers(tool)
                                                            ? Missing.UNAVAILABLE
                                                            : !complete
                                                                    ? Missing.INCOMPLETE
                                                                    : offered.computeIfAbsent(
                                                                                    counted.type(),
                                                                                    type -> reads.offers(
                                                                                            workspaceId,
                                                                                            accountId,
                                                                                            type))
                                                                            ? null
                                                                            : Missing.NO_ACCESS,
                                                    compared))
                                            .toList(),
                                    types.ofTool(tool.path()).stream()
                                            .filter(WorkTypes.Type::stored)
                                            .map(type -> types.key(type.code()))
                                            .sorted()
                                            .map(type -> open(workspaceId, act, query, type))
                                            .toList());
                        })
                        .toList(),
                query.text(),
                reads.list(workspaceId, act, query, null, null, size));
    }

    /**
     * @param missing why no number can be said, or null
     * @param compared whether the history of the period before is known
     */
    private WorkOverviewCountDTO count(
            WorkItemQuery query,
            WorkTypes.Counted counted,
            @Nullable WorkCountGroupDTO group,
            @Nullable Missing missing,
            boolean compared) {
        var type = types.key(counted.type().code());
        var from = query.day("from");
        boolean daily = query.days() <= DAYS;
        var starts = daily
                ? from.datesUntil(query.day("to")).toList()
                : from.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                        .datesUntil(query.day("to"), Period.ofWeeks(1))
                        .toList();
        var total = missing != null ? null : group == null ? Integer.valueOf(0) : group.count();
        // The list of counts and this class decide in the same way. If they ever differ, no number is the safe answer.
        var reason = total == null && missing == null ? Missing.INCOMPLETE : missing;
        var before = total == null || !compared
                ? null
                : group == null || group.before() == null
                        ? Integer.valueOf(0)
                        : group.before().count();
        List<Integer> numbers =
                group == null ? Collections.nCopies(starts.size(), 0) : daily ? group.days() : group.weeks();
        return new WorkOverviewCountDTO(
                type + "." + counted.measure().toLowerCase(Locale.ROOT),
                type,
                counted.measure(),
                total,
                reason,
                before,
                daily ? Bucket.DAY : Bucket.WEEK,
                total == null || numbers == null ? null : buckets(starts, numbers),
                query.with("type", type).with("event", counted.measure()).text());
    }

    private static List<WorkOverviewBucketDTO> buckets(List<LocalDate> starts, List<Integer> numbers) {
        return IntStream.range(0, starts.size())
                .mapToObj(index -> new WorkOverviewBucketDTO(starts.get(index), numbers.get(index)))
                .toList();
    }

    private WorkOverviewOpenDTO open(long workspaceId, PersonAct act, WorkItemQuery query, String type) {
        var values = new TreeMap<String, List<String>>();
        values.put("type", List.of(type));
        values.put("status", OPEN);
        if (query.has("person")) values.put("person", query.all("person"));
        var counts = reads.counts(workspaceId, act, new WorkItemQuery(values), List.of("status"));
        var total = counts.total();
        return new WorkOverviewOpenDTO(
                type,
                total == null ? null : total.count(),
                total == null
                        ? List.of()
                        : counts.groups().stream()
                                .filter(group -> group.count() != null)
                                .map(group -> new WorkOverviewStatusDTO(
                                        Objects.requireNonNull(group.by().get("status")),
                                        Objects.requireNonNull(group.count()),
                                        group.query(),
                                        group.oldest()))
                                .toList());
    }
}
