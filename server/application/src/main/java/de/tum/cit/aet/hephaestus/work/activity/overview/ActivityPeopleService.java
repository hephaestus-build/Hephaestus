package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityActionDTO;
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
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.DirectoryWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityDTO.PublicActivityRepositoryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityPersonDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PublicActivityWorkDTO.PublicActivityWorkSummaryDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO.WorkItemType;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.State;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmMemberRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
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
    private final ScmMemberRepository members;
    private final WorkItemQueryRepository workItems;
    private final IdentityProviderLookup providers;
    private final Clock clock;
    private final PublicRepositoryVisibility visibility;
    private final PublicActivityWorkQueryRepository publicWork;
    private final WorkspaceMemberships memberships;
    private final WorkspaceQueries workspaces;
    private final RepositoryReadAccess access;
    private final WorkspaceTeamSettingsService teamSettings;
    private final WorkspaceAccessService workspaceAccess;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityPeopleDTO people(
            long workspace, ActivityPeopleRangeParams params, @Nullable String team, Set<String> repositoryKeys) {
        var facets = memberFacets(workspace);
        var scope = select(workspace, team, repositoryKeys, facets.teams(), facets.repositories());
        return aggregate(scope, params, facets.teams(), facets.repositories());
    }

    private ActivityFacetsDTO memberFacets(long workspace) {
        var organizationId = workspaces.organizationId(workspace);
        var teams = organizationId
                .map(id -> queries.teams(
                        workspace, id, teamSettings.getExcludedTeamIds(workspace, id, !workspaceAccess.isAdmin())))
                .orElseGet(List::of);
        return new ActivityFacetsDTO(repositories(workspace, organizationId.orElse(null)), teams);
    }

    private List<ActivityRepositoryDTO> publicRepositories(long workspace) {
        return queries.publicRepositories(
                workspace, workspaces.organizationId(workspace).orElse(null), visibility.maxAgeSeconds());
    }

    /** The monitored repositories that member Activity reads: those {@link #readable(long, Collection)} admits. */
    private List<ActivityRepositoryDTO> repositories(long workspace, @Nullable Long organizationId) {
        var monitored = queries.repositories(workspace, organizationId);
        var readable = readable(
                workspace, monitored.stream().map(ActivityRepositoryDTO::id).toList());
        return monitored.stream()
                .filter(repository -> readable.contains(repository.id()))
                .toList();
    }

    /**
     * The repositories among {@code repositoryIds} that every current member may read on the provider (ADR 0125
     * decision 11), as {@link RepositoryReadAccess} confirms it.
     */
    Set<Long> readable(long workspace, Collection<Long> repositoryIds) {
        return access.confirmedForAll(workspace, repositoryIds, () -> memberships.currentAccountIds(workspace));
    }

    /**
     * The repositories among {@code repositoryIds} that one account may read on the provider, with the same proof as
     * {@link #readable(long, Collection)}. Only for what that account alone is shown: other members can lack access.
     */
    Set<Long> readableBy(long workspace, Collection<Long> repositoryIds, long accountId) {
        return access.confirmedForAll(workspace, repositoryIds, () -> List.of(accountId));
    }

    /** What {@link #people} lists to narrow by, without counting anyone. No period or scope changes it. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityFacetsDTO facets(long workspace) {
        return memberFacets(workspace);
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
        var repositories = publicRepositories(workspace);
        var selected = select(workspace, null, repositoryKeys, List.of(), repositories);
        var scope = ActivityScope.published(
                workspace, selected.repositoryIds(), withoutAccount(contributorsWithoutAccount));
        return aggregate(scope, params, List.of(), repositories);
    }

    private static ActivityScope.WithoutAccount withoutAccount(boolean shown) {
        return shown ? ActivityScope.WithoutAccount.SHOWN : ActivityScope.WithoutAccount.HIDDEN;
    }

    private ActivityPeopleDTO aggregate(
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
                        scope,
                        range,
                        totals.values().stream()
                                .filter(row -> row.kind() == ActivityContributorKind.PERSON)
                                .map(ActivityPeopleQueryRepository.CountRow::getActorId)
                                .toList());
        List<ActivityPersonDTO> all = totals.values().stream()
                .map(row -> new ActivityPersonDTO(
                        row.person(),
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
        var facets = memberFacets(workspace);
        var repositories = facets.repositories();
        var contributor = queries.contributor(
                workspace,
                userId,
                own,
                repositories.stream().map(ActivityRepositoryDTO::id).toList());
        var scope = select(workspace, team, repositoryKeys, facets.teams(), repositories);
        var range = params.resolve(clock, () -> queries.findEarliest(scope));
        return detail(scope, range, userId, own, contributor, repositories);
    }

    /** A directory page and a profile use the same order and the same scope as shared project activity. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<Long, DirectoryWorkDTO> directoryWork(long workspace, Set<Long> actors, int limit) {
        if (actors.isEmpty()) return Map.of();
        var shared =
                repositories(workspace, workspaces.organizationId(workspace).orElse(null));
        if (shared.isEmpty()) return Map.of();
        var scope = select(workspace, null, Set.of(), List.of(), shared);
        var latest = queries.lastWork(scope, new TimeRange(Instant.EPOCH, clock.instant()), actors);
        var items = queries.openByPerson(scope, actors, limit + 1);
        var open = items.stream().collect(Collectors.groupingBy(ActivityPeopleQueryRepository.OpenRow::getActorId));
        var subjects = items.stream()
                .filter(row -> row.getType().equals("PULL_REQUEST"))
                .map(row -> new OpenWorkService.ReviewSubject(row.getSourceId(), row.getProviderId(), row.getActorId()))
                .toList();
        var reviewers = OpenWorkService.reviewers(workItems, providers, subjects);
        var visible = reviewers.isEmpty() ? Set.<Long>of() : members.visibleMemberIds(workspace);
        var result = new LinkedHashMap<Long, DirectoryWorkDTO>();
        for (long actor : actors) {
            var rows = open.getOrDefault(actor, List.of());
            var last = latest.get(actor);
            result.put(
                    actor,
                    new DirectoryWorkDTO(
                            rows.stream()
                                    .limit(limit)
                                    .map(row -> row.item(reviewers.getOrDefault(row.getSourceId(), List.of()).stream()
                                            .filter(reviewer -> visible.contains(
                                                    reviewer.user().id()))
                                            .toList()))
                                    .toList(),
                            rows.size() > limit,
                            last));
        }
        return result;
    }

    public record VisibleContributor(UserInfoDTO person, ActivityContributorKind kind) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public VisibleContributor visibleContributor(long workspace, long userId) {
        var contributor = queries.contributor(
                workspace,
                userId,
                CurrentScmIdentityHolder.getAccountActorIds().contains(userId),
                repositories(workspace, workspaces.organizationId(workspace).orElse(null)).stream()
                        .map(ActivityRepositoryDTO::id)
                        .toList());
        return new VisibleContributor(contributor.person(), contributor.kind());
    }

    private ActivityPersonDetailDTO detail(
            ActivityScope scope,
            TimeRange range,
            long userId,
            boolean own,
            ActivityPeopleQueryRepository.Contributor contributor,
            List<ActivityRepositoryDTO> repositories) {
        var rows = queries.people(scope, range, userId, own);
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
                own && queries.coverage(scope).covers(range),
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
        var repositories = publicRepositories(workspace);
        var selected = select(workspace, null, repositoryKeys, List.of(), repositories);
        var scope = ActivityScope.published(
                workspace, selected.repositoryIds(), withoutAccount(contributorsWithoutAccount));
        var contributor = publicContributor(scope, login);
        var range = params.resolve(clock, () -> queries.findEarliest(scope));
        return PublicActivityPersonDetailDTO.from(
                detail(scope, range, contributor.person().id(), false, contributor, repositories));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public CursorPageDTO<PublicActivityWorkDTO> publicPersonWork(
            long workspaceId,
            String login,
            ActivityPeopleRangeParams params,
            Set<String> repositoryKeys,
            ActivityWorkFilterParams page,
            boolean contributorsWithoutAccount) {
        var repositories = publicRepositories(workspaceId);
        var selected = select(workspaceId, null, repositoryKeys, List.of(), repositories);
        var scope = ActivityScope.published(
                workspaceId, selected.repositoryIds(), withoutAccount(contributorsWithoutAccount));
        var contributor = publicContributor(scope, login);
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
                        .map(group -> new PublicActivityWorkDTO(
                                group.getId(),
                                new PublicActivityWorkSummaryDTO(
                                        WorkItemType.valueOf(group.getType()),
                                        group.getNumber(),
                                        group.getTitle(),
                                        State.valueOf(group.getState()),
                                        group.getDraft(),
                                        group.getHtmlUrl(),
                                        new PublicActivityRepositoryDTO(
                                                group.getRepositoryKey(), group.getRepositoryName())),
                                PublicActivityPersonDetailDTO.SUPPORTED_KINDS.stream()
                                        .filter(kind -> group.count(kind) > 0)
                                        .map(kind -> new ActivityActionDTO(kind, Math.toIntExact(group.count(kind))))
                                        .toList(),
                                group.getLastOccurredAt()))
                        .toList(),
                hasNext
                        ? new ActivityWorkCursor(
                                        range.to(),
                                        content.getLast().getLastOccurredAt(),
                                        content.getLast().getId())
                                .encode()
                        : null);
    }

    private ActivityPeopleQueryRepository.Contributor publicContributor(ActivityScope scope, String login) {
        var matches = scope.repositoryIds().isEmpty()
                ? List.<ActivityPeopleQueryRepository.ContributorRow>of()
                : queries.findPublicContributor(scope, login);
        if (matches.size() != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This public activity page is not available.");
        }
        var person = matches.getFirst();
        return new ActivityPeopleQueryRepository.Contributor(person.person(), person.kind());
    }

    ActivityScope select(
            long workspace,
            @Nullable String team,
            Set<String> repositoryKeys,
            List<ActivityTeamDTO> teams,
            List<ActivityRepositoryDTO> repositories) {
        Long teamId = team == null
                ? null
                : teams.stream()
                        .filter(candidate -> Long.toString(candidate.id()).equals(team)
                                || candidate.key().equals(team))
                        .map(candidate -> candidate.id())
                        .findFirst()
                        .orElseThrow(() -> new EntityNotFoundException("Team", team));
        Set<Long> selected = repositories.stream()
                .filter(repo -> repositoryKeys.isEmpty() || repositoryKeys.contains(repo.key()))
                .map(repo -> repo.id())
                .collect(Collectors.toSet());
        if (!repositoryKeys.isEmpty() && selected.size() != repositoryKeys.size()) {
            throw new EntityNotFoundException("Repository", String.join(",", repositoryKeys));
        }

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
