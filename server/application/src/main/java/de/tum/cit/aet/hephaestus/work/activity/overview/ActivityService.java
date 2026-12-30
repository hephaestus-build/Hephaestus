package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository.WorkGroup;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkListDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keyset-paged work for the Activity and Workspace activity pages. The pages are read in one snapshot. The reader's
 * reviews are added after it, because that read can ask the tools of the work.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ActivityService {

    private final ActivityQueryRepository queries;
    private final ScmReferences references;
    private final ActivityScopeResolver scopes;
    private final ActivityWorkAssembler workAssembler;
    private final ActivityPeopleService people;
    private final ActivityPeopleQueryRepository peopleQueries;
    private final ActivityOutcomes outcomes;
    private final Snapshot snapshot;
    private final Clock clock;

    @Component
    @ConditionalOnServerRole
    static class Snapshot {
        @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
        public <T> T read(Supplier<T> read) {
            return read.get();
        }
    }

    @Transactional(propagation = Propagation.NEVER)
    public CursorPageDTO<ActivityWorkDTO> ownWork(
            long workspaceId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityWorkFilterParams page) {
        return withOutcomes(workspaceId, snapshot.read(() -> {
            var scope = ownScope(workspaceId, team, repositoryKeys);
            return work(scope, page.range(params, clock, () -> peopleQueries.findEarliest(scope)), page);
        }));
    }

    @Transactional(propagation = Propagation.NEVER)
    public ActivityWorkListDTO ownWorkList(
            long workspaceId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys,
            @Nullable Set<ActivityKind> kinds) {
        return withOutcomes(workspaceId, snapshot.read(() -> {
            var scope = ownScope(workspaceId, team, repositoryKeys);
            return workList(scope, params.resolve(clock, () -> peopleQueries.findEarliest(scope)), kinds);
        }));
    }

    /** The combined page orders ties by admitted item id. The ledger orders them by mirror group. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<ActivityWorkDTO> sourceWork(SourceActivityReader.Query query) {
        var filters = people.filters(query.workspaceId());
        var imports = filters.all().imports().stream()
                .filter(row -> query.source() == null
                        || Long.toString(row.connectionId()).equals(query.source()))
                .collect(Collectors.toSet());
        if (imports.isEmpty()) return List.of();
        var all = new ActivityScope(query.workspaceId(), Set.of(), Set.of(), imports);
        var actors = query.own() ? CurrentScmIdentityHolder.getAccountActorIds() : actors(all, query.range());
        var team = query.team();
        if (team == null) return sourcePage(query, all.of(actors));

        // Repository and label settings apply on the team's own source. A linked account carries
        // membership to other sources, where the reader's existing imports still bound the read.
        var included = actors.stream().filter(team.actorIds()::contains).collect(Collectors.toSet());
        if (included.isEmpty()) return List.of();
        var local = filters.teams().stream()
                .filter(entry -> team.teamIds().contains(entry.id()))
                .map(entry -> entry.reference())
                .filter(ProviderReference.Visible.class::isInstance)
                .map(ProviderReference.Visible.class::cast)
                .map(reference -> reference.origin().sourceKey())
                .collect(Collectors.toSet());
        if (local.isEmpty()) return List.of();
        var scopes = imports.stream()
                .collect(Collectors.partitioningBy(
                        row -> local.contains(Long.toString(row.connectionId())), Collectors.toSet()));
        return scopes.entrySet().stream()
                .filter(part -> !part.getValue().isEmpty())
                .flatMap(part -> sourcePage(
                        query,
                        new ActivityScope(
                                query.workspaceId(),
                                included,
                                part.getKey() ? team.teamIds() : Set.of(),
                                part.getValue()))
                        .stream())
                .sorted(SOURCE_ORDER)
                .limit(query.limit())
                .toList();
    }

    /** What the shown people and the reader did on the repository work that the reader may open, on all connections. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<ActivityQueryRepository.Day> days(long workspaceId, TimeRange range) {
        var all = allReadable(workspaceId);
        if (all.imports().isEmpty()) return List.of();
        var people = new HashSet<>(actors(all, range));
        // A member whom the workspace hides still has their own work.
        people.addAll(CurrentScmIdentityHolder.getAccountActorIds());
        var scope = all.of(people);
        return scope.actorIds().isEmpty() ? List.of() : queries.days(scope, ActivityKind.eventTypes(Set.of()), range);
    }

    private static final Comparator<ActivityWorkDTO> SOURCE_ORDER = Comparator.comparing(
                    ActivityWorkDTO::lastOccurredAt)
            .thenComparingLong(row -> Long.parseLong(Objects.requireNonNull(row.itemId())))
            .reversed();

    private List<ActivityWorkDTO> sourcePage(SourceActivityReader.Query query, ActivityScope scope) {
        var before = query.before();
        // Revisit the full boundary timestamp, including ties on the other side of a ledger page.
        String cursor = before == null
                ? null
                : new ActivityWorkCursor(
                                query.range().to(),
                                before.at().truncatedTo(ChronoUnit.MICROS).plus(1, ChronoUnit.MICROS),
                                "")
                        .encode();
        var selected = new TreeSet<>(SOURCE_ORDER);
        do {
            var batch =
                    work(scope, query.range(), new ActivityWorkFilterParams(null, cursor, Math.max(query.limit(), 30)));
            for (var row : batch.content()) {
                var at = row.lastOccurredAt();
                if (selected.size() == query.limit()
                        && at.isBefore(selected.last().lastOccurredAt())) return List.copyOf(selected);
                if (row.itemId() == null
                        || row.work() == null
                        || row.occurrences().isEmpty()
                        || !row.occurrences().getFirst().occurredAt().equals(at)) continue;
                if (before != null
                        && (at.isAfter(before.at())
                                || (at.equals(before.at()) && Long.parseLong(row.itemId()) >= before.itemId())))
                    continue;
                selected.add(row);
                if (selected.size() > query.limit()) selected.pollLast();
            }
            cursor = batch.nextCursor();
        } while (cursor != null);
        return List.copyOf(selected);
    }

    private ActivityScope ownScope(long workspaceId, @Nullable String team, Set<String> repositoryKeys) {
        if (allSources(team, repositoryKeys)) {
            return allReadable(workspaceId).of(CurrentScmIdentityHolder.getAccountActorIds());
        }
        var selected = workspaceScope(workspaceId, team, repositoryKeys);
        return personScope(selected, scopes.ownActor(selected));
    }

    // Only the item lists can span sources. A login, team or project path is local to one source.
    private static boolean allSources(@Nullable String team, Set<String> repositoryKeys) {
        return team == null && repositoryKeys.equals(Set.of("source:*"));
    }

    private ActivityScope allReadable(long workspaceId) {
        return people.filters(workspaceId).all();
    }

    @Transactional(propagation = Propagation.NEVER)
    public CursorPageDTO<ActivityWorkDTO> personWork(
            long workspaceId,
            long userId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityWorkFilterParams page) {
        var rows = snapshot.read(
                () -> personPage(personScope(workspaceScope(workspaceId, team, repositoryKeys), userId), params, page));
        return isReader(userId) ? withOutcomes(workspaceId, rows) : rows;
    }

    /** All of a person's work in the range at once. */
    @Transactional(propagation = Propagation.NEVER)
    public ActivityWorkListDTO personWorkList(
            long workspaceId,
            long userId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys,
            @Nullable Set<ActivityKind> kinds) {
        var list = snapshot.read(() -> {
            var scope = personScope(workspaceScope(workspaceId, team, repositoryKeys), userId);
            return workList(scope, params.resolve(clock, () -> peopleQueries.findEarliest(scope)), kinds);
        });
        return isReader(userId) ? withOutcomes(workspaceId, list) : list;
    }

    private CursorPageDTO<ActivityWorkDTO> personPage(
            ActivityScope person, ActivityPeopleRangeParams params, ActivityWorkFilterParams page) {
        return work(person, page.range(params, clock, () -> peopleQueries.findEarliest(person)), page);
    }

    /** Reviews never join a list of one other person's work. */
    private static boolean isReader(long userId) {
        return CurrentScmIdentityHolder.getAccountActorIds().contains(userId);
    }

    private ActivityScope personScope(ActivityScope selected, long userId) {
        long workspaceId = selected.workspaceId();
        peopleQueries.contributor(selected.page(references.page(workspaceId)), selected, userId, isReader(userId));
        return selected.of(Set.of(userId));
    }

    /**
     * One page of activity grouped by the pull request or issue it happened on, latest first, starting after the
     * page's cursor.
     */
    @Transactional(propagation = Propagation.NEVER)
    public CursorPageDTO<ActivityWorkDTO> work(
            long workspaceId,
            @Nullable String login,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityPeopleRangeParams params,
            ActivityWorkFilterParams page) {
        if (login != null) {
            var ofPerson = snapshot.read(() -> {
                var scope = workspaceScope(workspaceId, team, repositoryKeys);
                long userId = scopes.member(scope, login).getId();
                return new PersonPage(userId, personPage(personScope(scope, userId), params, page));
            });
            return isReader(ofPerson.userId()) ? withOutcomes(workspaceId, ofPerson.rows()) : ofPerson.rows();
        }
        return withOutcomes(workspaceId, snapshot.read(() -> {
            var scope = selectedScope(workspaceId, team, repositoryKeys);
            var range = page.range(params, clock, () -> peopleQueries.findEarliest(scope));
            return work(scope.of(actors(scope, range)), range, page);
        }));
    }

    private record PersonPage(long userId, CursorPageDTO<ActivityWorkDTO> rows) {}

    /** All work of the workspace or the team in the range at once. */
    @Transactional(propagation = Propagation.NEVER)
    public ActivityWorkListDTO workList(
            long workspaceId,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityPeopleRangeParams params,
            @Nullable Set<ActivityKind> kinds) {
        return withOutcomes(workspaceId, snapshot.read(() -> {
            var scope = selectedScope(workspaceId, team, repositoryKeys);
            var range = params.resolve(clock, () -> peopleQueries.findEarliest(scope));
            return workList(scope.of(actors(scope, range)), range, kinds);
        }));
    }

    private CursorPageDTO<ActivityWorkDTO> withOutcomes(long workspaceId, CursorPageDTO<ActivityWorkDTO> page) {
        return new CursorPageDTO<>(withOutcomes(workspaceId, page.content()), page.nextCursor());
    }

    private ActivityWorkListDTO withOutcomes(long workspaceId, ActivityWorkListDTO list) {
        return new ActivityWorkListDTO(
                list.from(), list.to(), list.coverage(), list.tooLong(), withOutcomes(workspaceId, list.content()));
    }

    private List<ActivityWorkDTO> withOutcomes(long workspaceId, List<ActivityWorkDTO> rows) {
        var items = rows.stream()
                .map(ActivityWorkDTO::itemId)
                .filter(Objects::nonNull)
                .map(Long::valueOf)
                .toList();
        if (items.isEmpty()) return rows;
        var reviews = SecurityUtils.getCurrentAccountId()
                .map(reader -> outcomes.forReader(workspaceId, reader, items))
                .orElseGet(Map::of);
        return rows.stream()
                .map(row -> row.itemId() == null ? row : row.withOutcome(reviews.get(Long.valueOf(row.itemId()))))
                .toList();
    }

    private ActivityScope selectedScope(long workspaceId, @Nullable String team, Set<String> repositoryKeys) {
        return allSources(team, repositoryKeys)
                ? allReadable(workspaceId)
                : workspaceScope(workspaceId, team, repositoryKeys);
    }

    private ActivityScope workspaceScope(long workspaceId, @Nullable String team, Set<String> repositoryKeys) {
        return people.selected(people.filters(workspaceId), team, repositoryKeys);
    }

    private Set<Long> actors(ActivityScope scope, TimeRange range) {
        return Set.copyOf(peopleQueries.findActorIds(scope, range));
    }

    private ActivityWorkListDTO workList(ActivityScope scope, TimeRange range, @Nullable Set<ActivityKind> kinds) {
        var list = work(scope, range, new ActivityWorkFilterParams(kinds, null, ActivityWorkListDTO.LIMIT));
        boolean tooLong = list.nextCursor() != null;
        return new ActivityWorkListDTO(
                range.from(), range.to(), peopleQueries.coverage(scope), tooLong, tooLong ? List.of() : list.content());
    }

    private CursorPageDTO<ActivityWorkDTO> work(ActivityScope scope, TimeRange range, ActivityWorkFilterParams page) {
        ActivityWorkCursor after = page.position(range);
        if (scope.actorIds().isEmpty() || scope.imports().isEmpty()) {
            return CursorPageDTO.empty();
        }
        Set<ActivityEventType> eventTypes = page.eventTypes();
        List<WorkGroup> groups = scope.inTeams()
                ? queries.findWorkInTeams(scope, eventTypes, range, after, page.lookahead())
                : queries.findWork(scope, eventTypes, range, after, page.lookahead());
        boolean hasNext = groups.size() > page.pageSize();
        List<WorkGroup> content = hasNext ? groups.subList(0, page.pageSize()) : groups;
        if (content.isEmpty()) return CursorPageDTO.empty();
        var groupKeys = content.stream().map(WorkGroup::getId).toList();
        var recent = scope.inTeams()
                ? queries.recentInTeams(scope, eventTypes, range, groupKeys)
                : queries.recent(scope, eventTypes, range, groupKeys);
        return new CursorPageDTO<>(
                workAssembler.assemble(
                        scope,
                        content,
                        recent.stream()
                                .collect(Collectors.groupingBy(ActivityQueryRepository.Occurrence::getGroupKey))),
                hasNext ? ActivityWorkCursor.after(range, content.getLast()).encode() : null);
    }
}
