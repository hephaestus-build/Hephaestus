package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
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
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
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
    private final ScmReferences references;
    private final Clock clock;
    private final PublicRepositoryVisibility visibility;
    private final PublicActivityWorkQueryRepository publicWork;
    private final WorkspaceQueries workspaces;
    private final RepositoryReadAccess access;
    private final WorkspaceTeamSettingsService teamSettings;
    private final WorkspaceAccessService workspaceAccess;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityPeopleDTO people(
            long workspace, ActivityPeopleRangeParams params, @Nullable String team, Set<String> repositoryKeys) {
        var source = references.page(workspace);
        var facets = memberFacets(workspace, source);
        var scope = select(workspace, team, repositoryKeys, facets.teams(), facets.repositories());
        return aggregate(source, scope, params, facets.teams(), facets.repositories());
    }

    private ActivityFacetsDTO memberFacets(long workspace, ScmReferences.Page source) {
        var organizationId = workspaces.organizationId(workspace);
        var teams = organizationId
                .map(id -> queries.teams(
                        source,
                        workspace,
                        id,
                        teamSettings.getExcludedTeamIds(workspace, id, !workspaceAccess.isAdmin())))
                .orElseGet(List::of);
        return new ActivityFacetsDTO(repositories(workspace, organizationId.orElse(null), source), teams);
    }

    private List<ActivityRepositoryDTO> publicRepositories(long workspace, ScmReferences.Page source) {
        // The public selector must match the published reference, never an internal connection ID.
        return queries
                .publicRepositories(
                        source,
                        workspace,
                        workspaces.organizationId(workspace).orElse(null),
                        visibility.maxAgeSeconds())
                .stream()
                .map(repo -> new ActivityRepositoryDTO(
                        repo.id(),
                        repo.key(),
                        new PublicActivityRepositoryDTO(repo.key(), repo.reference()).reference()))
                .toList();
    }

    /** The monitored repositories that member Activity reads: those that the reader may read on the provider. */
    private List<ActivityRepositoryDTO> repositories(
            long workspace, @Nullable Long organizationId, ScmReferences.Page source) {
        var monitored = queries.repositories(source, workspace, organizationId);
        var reader = SecurityUtils.getCurrentAccountId().map(List::of).orElseGet(List::of);
        var readable = access.confirmedForAll(
                workspace, monitored.stream().map(ActivityRepositoryDTO::id).toList(), () -> reader);
        return monitored.stream()
                .filter(repository -> readable.contains(repository.id()))
                .toList();
    }

    /** The repositories among {@code repositoryIds} that one account may read on the provider. */
    Set<Long> readableBy(long workspace, Collection<Long> repositoryIds, long accountId) {
        return access.confirmedForAll(workspace, repositoryIds, () -> List.of(accountId));
    }

    /** What {@link #people} lists to narrow by, without counting anyone. No period or scope changes it. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityFacetsDTO facets(long workspace) {
        return memberFacets(workspace, references.page(workspace));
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
        var source = references.page(workspace);
        var repositories = publicRepositories(workspace, source);
        var selected = select(workspace, null, repositoryKeys, List.of(), repositories);
        var scope = ActivityScope.published(
                workspace, selected.repositoryIds(), withoutAccount(contributorsWithoutAccount));
        return aggregate(source, scope, params, List.of(), repositories);
    }

    private static ActivityScope.WithoutAccount withoutAccount(boolean shown) {
        return shown ? ActivityScope.WithoutAccount.SHOWN : ActivityScope.WithoutAccount.HIDDEN;
    }

    private ActivityPeopleDTO aggregate(
            ScmReferences.Page page,
            ActivityScope scope,
            ActivityPeopleRangeParams params,
            List<ActivityTeamDTO> teams,
            List<ActivityRepositoryDTO> repositories) {
        var range = params.resolve(clock, () -> queries.findEarliest(scope));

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
        List<ActivityPersonDTO> all = totals.values().stream()
                .map(row -> new ActivityPersonDTO(
                        row.person(page),
                        row.kind(),
                        row.counts(),
                        row.getFirstContribution(),
                        lastWork.get(row.getActorId()),
                        List.copyOf(weeks.getOrDefault(row.getActorId(), List.of()))))
                .toList();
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

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityPersonDetailDTO person(
            long workspace,
            long userId,
            ActivityPeopleRangeParams params,
            @Nullable String team,
            Set<String> repositoryKeys) {
        boolean own = CurrentScmIdentityHolder.getAccountActorIds().contains(userId);
        var source = references.page(workspace);
        var facets = memberFacets(workspace, source);
        var repositories = facets.repositories();
        var scope = select(workspace, team, repositoryKeys, facets.teams(), repositories);
        var contributor = queries.contributor(source, workspace, userId, own, List.copyOf(scope.repositoryIds()));
        var range = params.resolve(clock, () -> queries.findEarliest(scope));
        return detail(source, scope, range, userId, own, contributor, repositories);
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
            List<ActivityRepositoryDTO> repositories) {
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
                        repositories.stream()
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
        var source = references.page(workspace);
        var repositories = publicRepositories(workspace, source);
        var selected = select(workspace, null, repositoryKeys, List.of(), repositories);
        var scope = ActivityScope.published(
                workspace, selected.repositoryIds(), withoutAccount(contributorsWithoutAccount));
        var contributor = publicContributor(source, scope, login);
        var range = params.resolve(clock, () -> queries.findEarliest(scope));
        return PublicActivityPersonDetailDTO.from(
                detail(source, scope, range, contributor.person().id(), false, contributor, repositories));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public CursorPageDTO<PublicActivityWorkDTO> publicPersonWork(
            long workspaceId,
            String login,
            ActivityPeopleRangeParams params,
            Set<String> repositoryKeys,
            ActivityWorkFilterParams page,
            boolean contributorsWithoutAccount) {
        var source = references.page(workspaceId);
        var repositories = publicRepositories(workspaceId, source);
        var selected = select(workspaceId, null, repositoryKeys, List.of(), repositories);
        var scope = ActivityScope.published(
                workspaceId, selected.repositoryIds(), withoutAccount(contributorsWithoutAccount));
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

    /** A source selector chooses among the caller's verified actors, never an id from the address. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public long ownActor(long workspace, Set<String> repositoryKeys) {
        var selectors =
                repositoryKeys.stream().filter(key -> key.startsWith("source:")).toList();
        if (selectors.isEmpty()) {
            return CurrentScmIdentityHolder.getUserId()
                    .orElseThrow(() -> new EntityNotFoundException("SCM identity", "current account"));
        }
        if (selectors.size() != 1) throw new EntityNotFoundException("SCM identity", "current account");
        var page = references.page(workspace);
        var matches = CurrentScmIdentityHolder.getAccountActorIds().stream()
                .flatMap(actor -> queries.findContributor(workspace, actor, true, List.of(-1L)).stream())
                .filter(row -> matchesSource(row.person(page).reference(), selectors.getFirst()))
                .toList();
        if (matches.size() != 1) throw new EntityNotFoundException("SCM identity", "current account");
        return matches.getFirst().getId();
    }

    private static boolean matchesSource(ProviderReference reference, String selector) {
        return reference instanceof ProviderReference.Visible visible
                && selector.equals("source:" + visible.origin().sourceKey());
    }

    ActivityScope select(
            long workspace,
            @Nullable String team,
            Set<String> repositoryKeys,
            List<ActivityTeamDTO> teams,
            List<ActivityRepositoryDTO> repositories) {
        // A provider path cannot contain a colon. Resolve a source selector only against this
        // reader's facets, before matching paths that can be identical on different servers.
        var paths = new HashSet<>(repositoryKeys);
        var sources = paths.stream().filter(key -> key.startsWith("source:")).toList();
        if (sources.size() > 1) throw new EntityNotFoundException("Repository", String.join(",", sources));
        if (sources.isEmpty()) {
            var origins = repositories.stream()
                    .filter(repo -> paths.isEmpty() || paths.contains(repo.key()))
                    .map(ActivityRepositoryDTO::reference)
                    .filter(ProviderReference.Visible.class::isInstance)
                    .map(ProviderReference.Visible.class::cast)
                    .map(repo -> "source:" + repo.origin().sourceKey())
                    .distinct()
                    .sorted()
                    .toList();
            if (origins.size() > 1) {
                if (!paths.isEmpty() || team != null) {
                    throw new EntityNotFoundException("Repository", String.join(",", paths));
                }
                sources = List.of(origins.getFirst());
            }
        }
        if (!sources.isEmpty()) {
            String selector = sources.getFirst();
            paths.remove(selector);
            repositories = repositories.stream()
                    .filter(repo -> matchesSource(repo.reference(), selector))
                    .toList();
            if (repositories.isEmpty()) throw new EntityNotFoundException("Repository", selector);
            teams = teams.stream()
                    .filter(candidate -> matchesSource(candidate.reference(), selector))
                    .toList();
        }
        Long teamId = null;
        if (team != null) {
            var matches = teams.stream()
                    .filter(candidate -> candidate.key().equals(team))
                    .toList();
            if (matches.size() != 1) throw new EntityNotFoundException("Team", team);
            teamId = matches.getFirst().id();
        }
        var matches = repositories.stream()
                .filter(repo -> paths.isEmpty() || paths.contains(repo.key()))
                .toList();
        if (!paths.isEmpty()
                && (matches.size() != paths.size()
                        || matches.stream()
                                        .map(ActivityRepositoryDTO::key)
                                        .distinct()
                                        .count()
                                != paths.size())) {
            throw new EntityNotFoundException("Repository", String.join(",", paths));
        }
        var selected = matches.stream().map(ActivityRepositoryDTO::id).collect(Collectors.toSet());

        Set<Long> teamIds = new HashSet<>();
        if (teamId != null) {
            var pending = new ArrayDeque<Long>(List.of(teamId));
            while (!pending.isEmpty()) {
                Long next = pending.pop();
                if (teamIds.add(next)) {
                    teams.stream()
                            .filter(candidate -> next.equals(candidate.parentId()))
                            .map(ActivityTeamDTO::id)
                            .forEach(pending::add);
                }
            }
        }
        return new ActivityScope(workspace, Set.of(), Set.copyOf(teamIds), selected);
    }
}
