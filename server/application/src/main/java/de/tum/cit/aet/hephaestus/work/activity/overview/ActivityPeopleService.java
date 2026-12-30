package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionSeriesDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionSeriesDTO.ActivityActionBucketDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityBreakdownDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityContributorKind;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityCountsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityFacetsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityHighlightsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityLastWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPeopleDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPersonDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityPersonDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityRepositoryCountsDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityRepositoryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivitySparklineWeekDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityTeamDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityWeekDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityDTO.PublicActivityRepositoryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityPersonDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityWorkDTO.PublicActivityWorkSummaryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO.WorkItemType;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ActivityPeopleService {
    private final ActivityPeopleQueryRepository queries;
    private final ActivityScopeResolver scopes;
    private final SystemSecrets secrets;
    private final ScmReferences references;
    private final Clock clock;
    private final PublicRepositoryVisibility visibility;
    private final PublicActivityWorkQueryRepository publicWork;
    private final RepositoryReadAccess access;
    private final WorkspaceTeamSettingsService teamSettings;
    private final WorkspaceAccessService workspaceAccess;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityPeopleDTO people(
            long workspace, ActivityPeopleRangeParams params, @Nullable String team, Set<String> repositoryKeys) {
        var source = references.page(workspace);
        var filters = memberFilters(workspace, source);
        var scope = selected(filters, team, repositoryKeys);
        var facets = filters.facets();
        return aggregate(scope.page(source), scope, params, facets.teams(), facets.repositories());
    }

    ActivityScope selected(ActivityFilters filters, @Nullable String team, Set<String> repositoryKeys) {
        if (team == null || filters.teams().stream().noneMatch(entry -> team.equals(ActivityFilters.selector(entry))))
            return filters.select(team, repositoryKeys);
        var selected = filters.select(null, repositoryKeys);
        var ids = filters.descendants(team);
        var members = ActivityTeamAccess.members(queries, filters.workspaceId(), ids);
        return narrow(selected, ids, members.actorIds(), filters);
    }

    static ActivityScope narrow(ActivityScope selected, Set<Long> ids, Set<Long> actors, ActivityFilters filters) {
        boolean local = !selected.imports().isEmpty()
                && filters.teams().stream()
                        .anyMatch(team -> ids.contains(team.id())
                                && team.reference() instanceof ProviderReference.Visible visible
                                && visible.origin()
                                        .sourceKey()
                                        .equals(Long.toString(selected.source().connectionId())));
        return new ActivityScope(
                selected.workspaceId(),
                actors,
                local ? ids : Set.of(),
                actors.isEmpty() ? Set.of() : selected.imports());
    }

    ActivityFilters memberFilters(long workspace, ScmReferences.Page source) {
        var grants = SecurityUtils.getCurrentAccountId()
                .map(account -> access.confirmedByConnection(workspace, account))
                .orElseGet(Map::of);
        var rows = queries.findRepositories(workspace, false, 0).stream()
                .filter(row ->
                        grants.getOrDefault(row.getConnectionId(), Set.of()).contains(row.getId()))
                .toList();
        var teams = rows.stream()
                .map(ActivityPeopleQueryRepository.RepositoryRow::getOrganizationId)
                .filter(Objects::nonNull)
                .distinct()
                .flatMap(id -> queries
                        .teams(
                                source,
                                workspace,
                                id,
                                teamSettings.getExcludedTeamIds(workspace, id, !workspaceAccess.isAdmin()))
                        .stream())
                .toList();
        var offered = rows.stream()
                                .map(ActivityPeopleQueryRepository.RepositoryRow::getConnectionId)
                                .distinct()
                                .limit(2)
                                .count()
                        < 2
                ? teams
                : teams.stream()
                        .map(team -> new ActivityTeamDTO(
                                team.id(), ActivityFilters.selector(team), team.reference(), team.parentId()))
                        .toList();
        return new ActivityFilters(workspace, repositories(source, rows, false), offered);
    }

    private ActivityFilters publicFilters(long workspace, ScmReferences.Page source) {
        var rows = queries.findRepositories(workspace, true, visibility.maxAgeSeconds());
        return new ActivityFilters(workspace, repositories(source, rows, true), List.of());
    }

    private static List<ActivityFilters.Repository> repositories(
            ScmReferences.Page page, List<ActivityPeopleQueryRepository.RepositoryRow> rows, boolean published) {
        var result = new ArrayList<ActivityFilters.Repository>();
        for (var row : rows) {
            var reference =
                    page.onConnection(row.getConnectionId()).repository(row.getProviderId(), row.getId(), row.getKey());
            // Only the published key may select a public source.
            if (published) reference = new PublicActivityRepositoryDTO(row.getKey(), reference).reference();
            if (!(reference instanceof ProviderReference.Visible visible)) continue;
            result.add(new ActivityFilters.Repository(
                    new ActivityScope.Import(
                            row.getMonitorId(), row.getConnectionId(), row.getProviderId(), row.getId()),
                    "source:" + visible.origin().sourceKey(),
                    row.getPathCount() > 1,
                    new ActivityRepositoryDTO(row.getId(), row.getKey(), visible)));
        }
        return List.copyOf(result);
    }

    ActivityFilters filters(long workspace) {
        return memberFilters(workspace, references.page(workspace));
    }

    /** What {@link #people} lists to narrow by, without counting anyone. No period or scope changes it. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityFacetsDTO facets(long workspace) {
        return filters(workspace).facets();
    }

    /**
     * The public people. Contributors the page does not name are not counted either: a reader can narrow a count by
     * repository and period, and comparing two counts can single out one author they know.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public ActivityPeopleDTO publicPeople(
            long workspace,
            ActivityPeopleRangeParams params,
            Set<String> repositoryKeys,
            boolean contributorsWithoutAccount) {
        var pageSources = references.page(workspace).published(secrets);
        var filters = publicFilters(workspace, pageSources);
        var selected = repositoryKeys.isEmpty() ? filters.all() : filters.select(null, repositoryKeys);
        var scope = selected.published(withoutAccount(contributorsWithoutAccount));
        var repositories = filters.facets().repositories();
        var sources = filters.bySource();
        if (!repositoryKeys.isEmpty() || sources.size() < 2) {
            return aggregate(scope.page(pageSources), scope, params, List.of(), repositories);
        }
        // A public login is local to one source. Keep counts separate even when two imports share an actor.
        var range = params.resolve(clock, () -> queries.findEarliest(scope));
        var rows = sources.stream()
                .map(group -> group.all().published(scope.withoutAccount()))
                .flatMap(group -> contributors(group.page(pageSources), group, range).stream())
                .filter(row -> row.kind() == ActivityContributorKind.PERSON)
                .toList();
        return new ActivityPeopleDTO(
                range.from(),
                range.to(),
                new ActivityActionSeriesDTO(List.of(), List.of()),
                rows,
                List.of(),
                queries.coverage(scope),
                new ActivityHighlightsDTO(List.of()),
                repositories,
                List.of());
    }

    private static ActivityScope.WithoutAccount withoutAccount(boolean shown) {
        return shown ? ActivityScope.WithoutAccount.SHOWN : ActivityScope.WithoutAccount.HIDDEN;
    }

    ActivityPeopleDTO aggregate(
            ScmReferences.Page page,
            ActivityScope scope,
            ActivityPeopleRangeParams params,
            List<ActivityTeamDTO> teams,
            List<ActivityRepositoryDTO> repositories) {
        var range = params.resolve(clock, () -> queries.findEarliest(scope));

        var all = contributors(page, scope, range);
        var people = all.stream()
                .filter(row -> row.kind() == ActivityContributorKind.PERSON)
                .toList();
        var coverage = queries.coverage(scope);
        boolean firstKnown = coverage.totalRepositories() > 0
                && coverage.completeRepositories() == coverage.totalRepositories()
                && coverage.since() != null
                && range.from().isAfter(coverage.since());
        var highlights = new ActivityHighlightsDTO(people.stream()
                .filter(row -> firstKnown
                        && row.firstContributionAt() != null
                        && !row.firstContributionAt().isBefore(range.from())
                        && row.firstContributionAt().isBefore(range.to()))
                .map(row -> row.person().id())
                .toList());
        return new ActivityPeopleDTO(
                range.from(),
                range.to(),
                actionSeries(scope, range, 0, false),
                people,
                all.stream()
                        .filter(row -> row.kind() != ActivityContributorKind.PERSON)
                        .toList(),
                coverage,
                highlights,
                repositories,
                teams);
    }

    private List<ActivityPersonDTO> contributors(ScmReferences.Page page, ActivityScope scope, TimeRange range) {
        var rows = queries.findPeople(scope, range, 0, false);
        Map<Long, ActivityPeopleQueryRepository.CountRow> totals = new LinkedHashMap<>();
        Map<Long, List<ActivitySparklineWeekDTO>> weeks = new LinkedHashMap<>();
        for (var row : rows) {
            long person = row.getActorId();
            var week = row.getWeek();
            if (row.getTotal() == 1) {
                totals.put(person, row);
            } else if (week != null) {
                weeks.computeIfAbsent(person, key -> new ArrayList<>())
                        .add(new ActivitySparklineWeekDTO(week, row.getOpened() + row.getReviewed() + row.getIssues()));
            }
        }
        // The public list does not name anyone's work.
        Map<Long, ActivityLastWorkDTO> lastWork = scope.publicOnly()
                ? Map.of()
                : queries.lastWork(
                        page,
                        scope,
                        range,
                        totals.values().stream()
                                .filter(row -> row.kind() == ActivityContributorKind.PERSON)
                                .map(ActivityPeopleQueryRepository.CountRow::getActorId)
                                .toList());
        return totals.values().stream()
                .map(row -> new ActivityPersonDTO(
                        row.person(page),
                        row.kind(),
                        row.counts(),
                        row.getFirstContribution(),
                        lastWork.get(row.getActorId()),
                        List.copyOf(weeks.getOrDefault(row.getActorId(), List.of()))))
                .toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityPersonDetailDTO person(
            long workspace,
            long userId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys) {
        var page = references.page(workspace);
        var filters = memberFilters(workspace, page);
        var scope = selected(filters, team, repositoryKeys);
        return person(page, filters, scope, params, userId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityPersonDetailDTO ownActivity(
            long workspace, ActivityPeopleRangeParams params, @Nullable String team, Set<String> repositoryKeys) {
        var page = references.page(workspace);
        var filters = memberFilters(workspace, page);
        var scope = selected(filters, team, repositoryKeys);
        return person(page, filters, scope, params, scopes.ownActor(scope));
    }

    ActivityPersonDetailDTO person(
            ScmReferences.Page page,
            ActivityFilters filters,
            ActivityScope scope,
            ActivityPeopleRangeParams params,
            long userId) {
        boolean own = CurrentScmIdentityHolder.getAccountActorIds().contains(userId);
        var source = scope.page(page);
        var contributor = queries.contributor(source, scope, userId, own);
        var range = params.resolve(clock, () -> queries.findEarliest(scope));
        return detail(source, scope, range, userId, own, contributor, filters);
    }

    private ActivityActionSeriesDTO actionSeries(ActivityScope scope, TimeRange range, long person, boolean own) {
        if (scope.publicOnly()) return new ActivityActionSeriesDTO(List.of(), List.of());

        Map<Instant, List<ActivityActionDTO>> days = new LinkedHashMap<>();
        Map<Instant, List<ActivityActionDTO>> weeks = new LinkedHashMap<>();
        for (var row : queries.findActions(scope, range, person, own)) {
            var kind = ActivityKind.of(ActivityEventType.valueOf(row.getEventType()))
                    .orElseThrow();
            var buckets = row.getWeekly() ? weeks : days;
            buckets.computeIfAbsent(row.getBucketStart(), key -> new ArrayList<>())
                    .add(new ActivityActionDTO(kind, row.getOccurrences()));
        }
        return new ActivityActionSeriesDTO(buckets(days), buckets(weeks));
    }

    private static List<ActivityActionBucketDTO> buckets(Map<Instant, List<ActivityActionDTO>> counts) {
        return counts.entrySet().stream()
                .map(entry -> new ActivityActionBucketDTO(entry.getKey(), List.copyOf(entry.getValue())))
                .toList();
    }

    private ActivityPersonDetailDTO detail(
            ScmReferences.Page source,
            ActivityScope scope,
            TimeRange range,
            long userId,
            boolean own,
            ActivityPeopleQueryRepository.Contributor contributor,
            ActivityFilters filters) {
        var rows = queries.people(source, scope, range, userId, own);
        var total = rows.stream()
                .filter(ActivityPeopleQueryRepository.PersonCount::total)
                .findFirst()
                .orElseGet(() -> new ActivityPeopleQueryRepository.PersonCount(
                        contributor.person(),
                        contributor.kind(),
                        true,
                        null,
                        null,
                        null,
                        new ActivityCountsDTO(0, 0, 0, 0, 0, 0, 0, 0),
                        new ActivityBreakdownDTO(0, 0, 0, 0, 0, 0, 0)));
        var weeks = rows.stream()
                .filter(row -> row.week() != null)
                .map(row -> new ActivityWeekDTO(Objects.requireNonNull(row.week()), row.counts(), row.breakdown()))
                .toList();
        var byRepository = rows.stream()
                .filter(row -> row.repository() != null)
                .map(row -> new ActivityRepositoryCountsDTO(
                        filters.repositories().stream()
                                .filter(repo -> scope.imports().contains(repo.grant()))
                                .map(ActivityFilters.Repository::facet)
                                .filter(repo -> repo.id() == Objects.requireNonNull(row.repository()))
                                .findFirst()
                                .orElseThrow(),
                        row.counts(),
                        row.breakdown()))
                .toList();
        return new ActivityPersonDetailDTO(
                range.from(),
                range.to(),
                actionSeries(scope, range, userId, own),
                total.person(),
                total.kind(),
                total.counts(),
                total.firstContribution(),
                total.breakdown(),
                weeks,
                byRepository);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public PublicActivityPersonDetailDTO publicPerson(
            long workspace,
            String login,
            ActivityPeopleRangeParams params,
            Set<String> repositoryKeys,
            boolean contributorsWithoutAccount) {
        var pageSources = references.page(workspace).published(secrets);
        var filters = publicFilters(workspace, pageSources);
        var scope = filters.publicDetail(repositoryKeys).published(withoutAccount(contributorsWithoutAccount));
        var source = scope.page(pageSources);
        var contributor = publicContributor(source, scope, login);
        var range = params.resolve(clock, () -> queries.findEarliest(scope));
        return PublicActivityPersonDetailDTO.from(
                detail(source, scope, range, contributor.person().id(), false, contributor, filters));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public CursorPageDTO<PublicActivityWorkDTO> publicPersonWork(
            long workspaceId,
            String login,
            ActivityPeopleRangeParams params,
            Set<String> repositoryKeys,
            ActivityWorkFilterParams page,
            boolean contributorsWithoutAccount) {
        var pageSources = references.page(workspaceId).published(secrets);
        var filters = publicFilters(workspaceId, pageSources);
        var scope = filters.publicDetail(repositoryKeys).published(withoutAccount(contributorsWithoutAccount));
        var source = scope.page(pageSources);
        var contributor = publicContributor(source, scope, login);
        var kinds = page.kinds() == null || page.kinds().isEmpty()
                ? PublicActivityPersonDetailDTO.SUPPORTED_KINDS
                : List.copyOf(page.kinds());
        if (!PublicActivityPersonDetailDTO.SUPPORTED_KINDS.containsAll(kinds)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This kind is not published in public activity.");
        }
        var range = page.range(params, clock, () -> queries.findEarliest(scope));
        var groups = publicWork.findWork(
                scope,
                range,
                contributor.person().id(),
                false,
                new PublicActivityWorkQueryRepository.Selection(
                        kinds.stream().map(kind -> kind.eventType().name()).toList(), page.pageSize() + 1),
                page.position(range));

        boolean hasNext = groups.size() > page.pageSize();
        var content = hasNext ? groups.subList(0, page.pageSize()) : groups;
        return new CursorPageDTO<>(
                content.stream()
                        .map(group -> {
                            var repository = source.repository(
                                    group.getProviderId(), group.getRepositoryId(), group.getRepositoryKey());
                            var workKind = WorkItemType.valueOf(group.getType()) == WorkItemType.ISSUE
                                    ? ScmItemEvents.ISSUE
                                    : ScmItemEvents.PULL_REQUEST;
                            return new PublicActivityWorkDTO(
                                    group.getId(),
                                    new PublicActivityWorkSummaryDTO(
                                            WorkItemType.valueOf(group.getType()),
                                            source.work(
                                                    group.getProviderId(),
                                                    group.getWorkId(),
                                                    workKind,
                                                    group.getNumber(),
                                                    group.getTitle(),
                                                    group.getHtmlUrl(),
                                                    group.getDraft(),
                                                    repository),
                                            State.valueOf(group.getState()),
                                            group.getDraft(),
                                            new PublicActivityRepositoryDTO(group.getRepositoryKey(), repository)),
                                    PublicActivityPersonDetailDTO.SUPPORTED_KINDS.stream()
                                            .filter(kind -> group.count(kind) > 0)
                                            .map(kind ->
                                                    new ActivityActionDTO(kind, Math.toIntExact(group.count(kind))))
                                            .toList(),
                                    group.getLastOccurredAt());
                        })
                        .toList(),
                hasNext
                        ? new ActivityWorkCursor(
                                        range.to(),
                                        content.getLast().getLastOccurredAt(),
                                        content.getLast().getId())
                                .encode()
                        : null);
    }

    private ActivityPeopleQueryRepository.Contributor publicContributor(
            ScmReferences.Page source, ActivityScope scope, String login) {
        var matches = scope.repositoryIds().isEmpty()
                ? List.<ActivityPeopleQueryRepository.ContributorRow>of()
                : queries.findPublicContributor(scope, login);
        if (matches.size() != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This public activity page is not available.");
        }
        var person = matches.getFirst();
        return new ActivityPeopleQueryRepository.Contributor(person.person(source), person.kind());
    }
}
