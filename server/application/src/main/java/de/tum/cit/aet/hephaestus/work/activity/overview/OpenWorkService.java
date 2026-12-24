package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository.ReviewRequest;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository.StandingReview;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository.TeamReviewRequest;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.OpenWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.TeamRefDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemListDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryMonitors;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** What is open for one member right now. */
@Service
@RequiredArgsConstructor
public class OpenWorkService {

    /** Enough to see what is waiting; the provider's own lists are one link away. */
    static final int LIMIT = 50;

    private final WorkItemQueryRepository workItems;
    private final ActivityScopeResolver scopes;
    private final ActivityPeopleService people;
    private final WorkspaceRepositoryMonitors monitors;
    private final IdentityProviderLookup providers;

    /**
     * The open work of the member {@code login}, only from repositories that the account {@code reader} may read (ADR
     * 0125 decision 11). The reader is the signed-in account, which can be another member.
     */
    // One snapshot: which repositories the reader may read and their open work must come from the same commit.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OpenWorkDTO openWork(long workspaceId, String login, long reader) {
        User member = scopes.member(workspaceId, login);
        long userId = member.getId();
        Pageable first = PageRequest.ofSize(LIMIT);
        Set<Long> teamIds = scopes.memberTeams(workspaceId, member).stream()
                .map(Team::getId)
                .collect(Collectors.toSet());
        Set<Long> repositoryIds =
                people.readableBy(workspaceId, monitors.workspaceSourceRepositoryIds(workspaceId), reader);
        if (repositoryIds.isEmpty()) {
            WorkItemListDTO none = list(new SliceImpl<Issue>(List.of()), Map.of(), Map.of());
            return new OpenWorkDTO(none, none, none, none);
        }
        Slice<PullRequest> reviewRequests = workItems.findReviewRequests(workspaceId, repositoryIds, userId, first);
        Slice<PullRequest> teamReviewRequests = teamIds.isEmpty()
                ? new SliceImpl<>(List.of())
                : workItems.findTeamReviewRequests(workspaceId, repositoryIds, userId, teamIds, first);
        Slice<PullRequest> pullRequests = workItems.findOpenPullRequests(workspaceId, repositoryIds, userId, first);
        Map<Long, List<ReviewerDTO>> reviewers = reviewers(Stream.of(reviewRequests, teamReviewRequests, pullRequests)
                .flatMap(slice -> slice.getContent().stream())
                .toList());
        Map<Long, List<TeamRefDTO>> requestedTeams = requestedTeams(teamReviewRequests.getContent(), teamIds);
        return new OpenWorkDTO(
                list(reviewRequests, reviewers, Map.of()),
                list(teamReviewRequests, reviewers, requestedTeams),
                list(pullRequests, reviewers, Map.of()),
                list(workItems.findAssignedIssues(workspaceId, repositoryIds, userId, first), Map.of(), Map.of()));
    }

    private Map<Long, List<TeamRefDTO>> requestedTeams(List<PullRequest> pullRequests, Set<Long> teamIds) {
        if (pullRequests.isEmpty()) {
            return Map.of();
        }
        return workItems
                .findRequestedTeams(
                        pullRequests.stream().map(PullRequest::getId).toList(), teamIds)
                .stream()
                .collect(Collectors.groupingBy(
                        TeamReviewRequest::getPullRequestId,
                        Collectors.collectingAndThen(
                                Collectors.mapping(
                                        request -> new TeamRefDTO(request.getTeamId(), request.getTeamName()),
                                        Collectors.toList()),
                                teams -> teams.stream()
                                        .sorted(Comparator.comparing(TeamRefDTO::name, ActivityScopeResolver.NAMES))
                                        .toList())));
    }

    private Map<Long, List<ReviewerDTO>> reviewers(List<PullRequest> pullRequests) {
        if (pullRequests.isEmpty()) {
            return Map.of();
        }
        Set<Long> ids = pullRequests.stream().map(PullRequest::getId).collect(Collectors.toSet());
        var reviews = workItems.findStandingReviews(ids).stream()
                .collect(Collectors.groupingBy(StandingReview::getPullRequestId));
        var requests = workItems.findRequestedReviewers(ids).stream()
                .collect(Collectors.groupingBy(ReviewRequest::getPullRequestId));
        var instances = providers.requireByIds(
                pullRequests.stream().map(PullRequest::getProviderId).collect(Collectors.toSet()));
        Map<Long, List<ReviewerDTO>> reviewers = new HashMap<>();
        for (PullRequest pullRequest : pullRequests) {
            var instance = Objects.requireNonNull(instances.get(pullRequest.getProviderId()));
            reviewers.put(
                    pullRequest.getId(),
                    ReviewerStandings.of(
                            pullRequest.getAuthor(),
                            reviews.getOrDefault(pullRequest.getId(), List.of()),
                            requests.getOrDefault(pullRequest.getId(), List.of()),
                            instance.type() == IdentityProviderType.GITLAB));
        }
        return reviewers;
    }

    private static WorkItemListDTO list(
            Slice<? extends Issue> work,
            Map<Long, List<ReviewerDTO>> reviewers,
            Map<Long, List<TeamRefDTO>> requestedTeams) {
        return new WorkItemListDTO(
                work.getContent().stream()
                        .map(item -> {
                            WorkItemDTO dto = WorkItemDTO.from(item);
                            List<ReviewerDTO> listed = reviewers.get(item.getId());
                            List<TeamRefDTO> teams = requestedTeams.get(item.getId());
                            dto = listed == null ? dto : dto.withReviewers(listed);
                            return teams == null ? dto : dto.withRequestedTeams(teams);
                        })
                        .toList(),
                work.hasNext());
    }
}
