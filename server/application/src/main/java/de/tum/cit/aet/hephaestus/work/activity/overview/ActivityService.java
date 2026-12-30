package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository.WorkGroup;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityRepositoryDTO;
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
    public CursorPageDTO<ActivityWorkDTO> ownWork(
            long workspaceId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityWorkFilterParams page) {
        var scope = ownScope(workspaceId, team, repositoryKeys);
        return work(scope, page.range(params, clock, () -> peopleQueries.findEarliest(scope)), page, true);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityWorkListDTO ownWorkList(
            long workspaceId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys,
            @Nullable Set<ActivityKind> kinds) {
        var scope = ownScope(workspaceId, team, repositoryKeys);
        return workList(scope, params.resolve(clock, () -> peopleQueries.findEarliest(scope)), kinds, true);
    }

    private ActivityScope ownScope(long workspaceId, @Nullable String team, Set<String> repositoryKeys) {
        if (allSources(team, repositoryKeys)) {
            return allReadable(workspaceId).of(CurrentScmIdentityHolder.getAccountActorIds());
        }
        return personScope(
                workspaceScope(workspaceId, team, repositoryKeys), people.ownActor(workspaceId, repositoryKeys));
    }

    // Only the item lists can span sources. A login, team or project path is local to one source.
    private static boolean allSources(@Nullable String team, Set<String> repositoryKeys) {
        return team == null && repositoryKeys.equals(Set.of("source:*"));
    }

    private ActivityScope allReadable(long workspaceId) {
        var ids = people.facets(workspaceId).repositories().stream()
                .map(ActivityRepositoryDTO::id)
                .collect(Collectors.toUnmodifiableSet());
        return new ActivityScope(workspaceId, Set.of(), Set.of(), ids);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorPageDTO<ActivityWorkDTO> personWork(
            long workspaceId,
            long userId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityWorkFilterParams page) {
        var scope = personScope(workspaceScope(workspaceId, team, repositoryKeys), userId);
        return work(
                scope,
                page.range(params, clock, () -> peopleQueries.findEarliest(scope)),
                page,
                CurrentScmIdentityHolder.getAccountActorIds().contains(userId));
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
        var scope = personScope(workspaceScope(workspaceId, team, repositoryKeys), userId);
        return workList(
                scope,
                params.resolve(clock, () -> peopleQueries.findEarliest(scope)),
                kinds,
                CurrentScmIdentityHolder.getAccountActorIds().contains(userId));
    }

    private ActivityScope personScope(ActivityScope selected, long userId) {
        long workspaceId = selected.workspaceId();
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
        var scope = login == null && allSources(team, repositoryKeys)
                ? allReadable(workspaceId)
                : workspaceScope(workspaceId, team, repositoryKeys);
        if (login != null) {
            long userId = scopes.member(scope, login).getId();
            var person = personScope(scope, userId);
            return work(
                    person,
                    page.range(params, clock, () -> peopleQueries.findEarliest(person)),
                    page,
                    CurrentScmIdentityHolder.getAccountActorIds().contains(userId));
        }
        var range = page.range(params, clock, () -> peopleQueries.findEarliest(scope));
        return work(scope.of(actors(scope, range)), range, page, true);
    }

    /** All work of the workspace or the team in the range at once. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityWorkListDTO workList(
            long workspaceId,
            @Nullable String team,
            Set<String> repositoryKeys,
            ActivityPeopleRangeParams params,
            @Nullable Set<ActivityKind> kinds) {
        var scope = allSources(team, repositoryKeys)
                ? allReadable(workspaceId)
                : workspaceScope(workspaceId, team, repositoryKeys);
        var range = params.resolve(clock, () -> peopleQueries.findEarliest(scope));
        return workList(scope.of(actors(scope, range)), range, kinds, true);
    }

    private ActivityScope workspaceScope(long workspaceId, @Nullable String team, Set<String> repositoryKeys) {
        var facets = people.facets(workspaceId);
        return people.select(workspaceId, team, repositoryKeys, facets.teams(), facets.repositories());
    }

    private Set<Long> actors(ActivityScope scope, TimeRange range) {
        return Set.copyOf(peopleQueries.findActorIds(scope, range));
    }

    private ActivityWorkListDTO workList(
            ActivityScope scope, TimeRange range, @Nullable Set<ActivityKind> kinds, boolean includeOwnOutcomes) {
        var list = work(
                scope, range, new ActivityWorkFilterParams(kinds, null, ActivityWorkListDTO.LIMIT), includeOwnOutcomes);
        boolean tooLong = list.nextCursor() != null;
        return new ActivityWorkListDTO(
                range.from(), range.to(), peopleQueries.coverage(scope), tooLong, tooLong ? List.of() : list.content());
    }

    private CursorPageDTO<ActivityWorkDTO> work(
            ActivityScope scope, TimeRange range, ActivityWorkFilterParams page, boolean includeOwnOutcomes) {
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
                        recent.stream().collect(Collectors.groupingBy(ActivityQueryRepository.Occurrence::getGroupKey)),
                        includeOwnOutcomes),
                hasNext ? ActivityWorkCursor.after(range, content.getLast()).encode() : null);
    }
}
