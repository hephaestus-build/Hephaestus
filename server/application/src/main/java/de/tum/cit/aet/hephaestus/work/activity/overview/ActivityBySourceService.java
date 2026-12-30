package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivitySourcePeopleDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.OwnActivitySourceDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class ActivityBySourceService {
    private final ActivityPeopleService people;
    private final OpenWorkService openWork;
    private final ScmReferences references;
    private final GitProviderRegistry actors;
    private final Clock clock;
    private final ActivityPeopleQueryRepository queries;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<ActivitySourcePeopleDTO> people(
            long workspaceId, ActivityPeopleRangeParams params, @Nullable String team) {
        var page = references.page(workspaceId);
        var range = fixedEnd(params);
        var all = people.memberFilters(workspaceId, page);
        var ids = team == null ? Set.<Long>of() : all.descendants(team);
        var members = team == null ? null : ActivityTeamAccess.members(queries, workspaceId, ids);
        return all.bySource().stream()
                .map(filters -> {
                    var scope = members == null
                            ? filters.all()
                            : ActivityPeopleService.narrow(filters.all(), ids, members.actorIds(), filters);
                    var facets = filters.facets();
                    return new ActivitySourcePeopleDTO(
                            filters.tool(),
                            people.aggregate(scope.page(page), scope, range, facets.teams(), facets.repositories()));
                })
                .toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<OwnActivitySourceDTO> own(long workspaceId, ActivityPeopleRangeParams params, @Nullable String team) {
        var range = fixedEnd(params);
        var page = references.page(workspaceId);
        var verified = CurrentScmIdentityHolder.getAccountActorIds();
        var identities = actors.actors(verified).values().stream()
                .filter(actor -> verified.contains(actor.actorId()))
                .collect(Collectors.groupingBy(GitProviderRegistry.ActorProfile::providerId));
        var result = new ArrayList<OwnActivitySourceDTO>();
        var all = people.memberFilters(workspaceId, page);
        var ids = team == null ? Set.<Long>of() : all.descendants(team);
        var members = team == null ? null : ActivityTeamAccess.members(queries, workspaceId, ids);
        for (var filters : all.bySource()) {
            var scope = members == null
                    ? filters.all()
                    : ActivityPeopleService.narrow(filters.all(), ids, members.actorIds(), filters);
            if (scope.imports().isEmpty()) continue;
            var source = scope.source();
            var matches = identities.getOrDefault(source.providerId(), List.of());
            if (matches.size() != 1) continue;
            long userId = matches.getFirst().actorId();
            if (members != null && !members.actorIds().contains(userId)) continue;
            var current = people.person(page, filters, scope, range, userId);
            var duration = Duration.between(current.from(), current.to());
            var previous = "all".equals(range.range()) || duration.isZero()
                    ? null
                    : people.person(
                            page,
                            filters,
                            scope,
                            new ActivityPeopleRangeParams(
                                    "custom", current.from().minus(duration), current.from()),
                            userId);
            result.add(new OwnActivitySourceDTO(
                    filters.tool(),
                    current,
                    previous,
                    openWork.read(
                            workspaceId,
                            source.connectionId(),
                            scope.repositories(Feature.CHANGES),
                            scope.repositories(Feature.ISSUES),
                            userId,
                            scope.page(page))));
        }
        return List.copyOf(result);
    }

    private ActivityPeopleRangeParams fixedEnd(ActivityPeopleRangeParams params) {
        var range = params.to() == null ? params.endingAt(clock.instant()) : params;
        return range.endingAt(range.resolve(clock, () -> null).to());
    }
}
