package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.platform.counts.SmallCounts;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository.WorkGroup;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityBreakdownDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityRepositoryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivitySummaryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkEventDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkListDTO;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Keyset-paged work for the Activity and Workspace activity pages. */
@Service
@RequiredArgsConstructor
public class ActivityService {

    private static final ActivitySummaryDTO.Count ZERO_WORK =
            new ActivitySummaryDTO.Count(null, 0, 0, 0, 0, 0, new ActivityBreakdownDTO(0, 0, 0, 0, 0, 0, 0));

    private final ActivityQueryRepository queries;
    private final ActivityScopeResolver scopes;
    private final ActivityWorkAssembler workAssembler;
    private final ActivityPeopleService people;
    private final ActivityPeopleQueryRepository peopleQueries;
    private final WorkspaceAccessService access;
    private final Clock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorPageDTO<ActivityWorkDTO> personWork(
            long workspaceId,
            long userId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityWorkFilterParams page) {
        var scope = personScope(workspaceId, userId, team, repositoryKeys);
        return work(scope, page.range(params, clock, () -> peopleQueries.findEarliest(scope)), page);
    }

    /** All of a person's work in the range at once. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityWorkListDTO personWorkList(
            long workspaceId,
            long userId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys,
            @Nullable Set<ActivityKind> kinds) {
        var scope = personScope(workspaceId, userId, team, repositoryKeys);
        return workList(scope, params.resolve(clock, () -> peopleQueries.findEarliest(scope)), kinds);
    }

    private ActivityScope personScope(
            long workspaceId, long userId, @Nullable String team, Set<String> repositoryKeys) {
        var facets = people.facets(workspaceId);
        var repositories = facets.repositories();
        peopleQueries.contributor(
                workspaceId,
                userId,
                CurrentScmIdentityHolder.getAccountActorIds().contains(userId),
                repositories.stream().map(ActivityRepositoryDTO::id).toList());
        return people.select(workspaceId, team, repositoryKeys, facets.teams(), repositories)
                .of(Set.of(userId));
    }

    /**
     * One page of activity grouped by the pull request or issue it happened on, latest first, starting after the
     * page's cursor.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorPageDTO<ActivityWorkDTO> work(
            long workspaceId,
            @Nullable String login,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityPeopleRangeParams params,
            ActivityWorkFilterParams page) {
        if (login != null) {
            long userId = scopes.member(workspaceId, login).getId();
            var person = personScope(workspaceId, userId, team, repositoryKeys);
            return work(person, page.range(params, clock, () -> peopleQueries.findEarliest(person)), page);
        }
        var scope = workspaceScope(workspaceId, team, repositoryKeys);
        var range = page.range(params, clock, () -> peopleQueries.findEarliest(scope));
        return work(scope.of(actors(scope, range)), range, page);
    }

    /** All work of the workspace or the team in the range at once. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityWorkListDTO workList(
            long workspaceId,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityPeopleRangeParams params,
            @Nullable Set<ActivityKind> kinds) {
        var scope = workspaceScope(workspaceId, team, repositoryKeys);
        var range = params.resolve(clock, () -> peopleQueries.findEarliest(scope));
        return workList(scope.of(actors(scope, range)), range, kinds);
    }

    private ActivityScope workspaceScope(long workspaceId, @Nullable String team, Set<String> repositoryKeys) {
        var facets = people.facets(workspaceId);
        return people.select(workspaceId, team, repositoryKeys, facets.teams(), facets.repositories());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivitySummaryDTO summary(
            long workspaceId, @Nullable String team, Set<String> repositoryKeys, ActivityPeopleRangeParams params) {
        var scope = workspaceScope(workspaceId, team, repositoryKeys);
        var range = params.resolve(clock, () -> peopleQueries.findEarliest(scope));
        var coverage = peopleQueries.coverage(scope);
        var counted = scope.of(actors(scope, range));
        if (counted.actorIds().isEmpty() || counted.repositoryIds().isEmpty()) {
            return new ActivitySummaryDTO(range.from(), range.to(), coverage, false, ZERO_WORK, List.of());
        }
        var buckets = peopleQueries.summarize(counted, range);
        return new ActivitySummaryDTO(
                range.from(),
                range.to(),
                coverage,
                coverage.covers(range)
                        && (access.isAdmin()
                                || SmallCounts.enough(counted.actorIds().size())),
                buckets.getFirst().toCount(),
                buckets.stream()
                        .skip(1)
                        .map(ActivityPeopleQueryRepository.SummaryRow::toCount)
                        .toList());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorPageDTO<ActivityWorkEventDTO> workEvents(
            long workspaceId,
            long workId,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityPeopleRangeParams params,
            @Nullable String cursor,
            int size) {
        var after = TimeUuidCursor.decode(cursor);
        var scope = workspaceScope(workspaceId, team, repositoryKeys);
        var range = params.resolve(clock, () -> peopleQueries.findEarliest(scope));
        var counted = scope.of(actors(scope, range));
        if (counted.actorIds().isEmpty() || counted.repositoryIds().isEmpty()) {
            return CursorPageDTO.empty();
        }
        var types = ActivityKind.eventTypes(Set.of());
        var position = after == null ? new TimeUuidCursor(range.from().minusSeconds(1), new UUID(0, 0)) : after;
        var limit = Limit.of(size + 1);
        var events = counted.inTeams()
                ? queries.findWorkEventsInTeams(counted, types, range, workId, position.at(), position.id(), limit)
                : queries.findWorkEvents(counted, types, range, workId, position.at(), position.id(), limit);
        var page = events.subList(0, Math.min(events.size(), size));
        var next = events.size() > size
                ? new TimeUuidCursor(
                                page.getLast().getOccurredAt(), page.getLast().getId())
                        .encode()
                : null;
        return new CursorPageDTO<>(workAssembler.assembleEvents(page), next);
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
        if (scope.actorIds().isEmpty() || scope.repositoryIds().isEmpty()) {
            return CursorPageDTO.empty();
        }
        Set<ActivityEventType> eventTypes = page.eventTypes();
        List<WorkGroup> groups = scope.inTeams()
                ? queries.findWorkInTeams(scope, eventTypes, range, after, page.lookahead())
                : queries.findWork(scope, eventTypes, range, after, page.lookahead());
        boolean hasNext = groups.size() > page.pageSize();
        List<WorkGroup> content = hasNext ? groups.subList(0, page.pageSize()) : groups;
        return new CursorPageDTO<>(
                workAssembler.assemble(content),
                hasNext ? ActivityWorkCursor.after(range, content.getLast()).encode() : null);
    }
}
