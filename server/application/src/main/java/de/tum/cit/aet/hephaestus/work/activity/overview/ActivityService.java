package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository.WorkGroup;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWorkListDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Keyset-paged work for the Activity and Workspace activity pages. */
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
        var selected = people.select(workspaceId, team, repositoryKeys, facets.teams(), repositories);
        peopleQueries.contributor(
                references.page(workspaceId),
                workspaceId,
                userId,
                CurrentScmIdentityHolder.getAccountActorIds().contains(userId),
                List.copyOf(selected.repositoryIds()));
        return selected.of(Set.of(userId));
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
