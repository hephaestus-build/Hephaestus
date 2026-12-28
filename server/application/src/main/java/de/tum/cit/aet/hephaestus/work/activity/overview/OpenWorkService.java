package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository.ReviewRequest;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository.StandingReview;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository.TeamReviewRequest;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.OpenWorkDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO.ReviewerState;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.TeamRefDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemListDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer.ReviewState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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

    /**
     * Comments precede verdicts. An undated standing GitLab approval is the current approvedBy state,
     * so it takes precedence over dated history; the provider's stated reviewer state still wins.
     */
    private static final Comparator<StandingReview> STANDING = Comparator.comparing(
                    (StandingReview review) -> review.getState() != PullRequestReview.State.COMMENTED)
            .thenComparing(StandingReview::getSubmittedAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(StandingReview::getId);

    private static final Comparator<ReviewerDTO> LISTED = Comparator.comparing(ReviewerDTO::state)
            .thenComparing(reviewer -> reviewer.user().name(), ActivityScopeResolver.NAMES)
            .thenComparing(reviewer -> reviewer.user().login(), ActivityScopeResolver.NAMES);

    private final WorkItemQueryRepository workItems;
    private final ActivityScopeResolver scopes;
    private final ActivityPeopleService people;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryRepository repositories;
    private final IdentityProviderLookup providers;

    /** The signed-in member's open work from repositories their account may read (ADR 0093 decision 1). */
    // One snapshot: which repositories the reader may read and their open work must come from the same commit.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OpenWorkDTO openWork(long workspaceId, long userId, long accountId) {
        return openWork(workspaceId, userId, accountId, Set.of());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OpenWorkDTO openWork(long workspaceId, long userId, long accountId, Set<String> repositoryKeys) {
        Pageable first = PageRequest.ofSize(LIMIT);
        Set<Long> teamIds = scopes.memberTeams(workspaceId, userId).stream()
                .map(Team::getId)
                .collect(Collectors.toSet());
        var monitored = monitors.workspaceSourceRepositoryIds(workspaceId);
        var candidates = repositoryKeys.isEmpty()
                ? monitored
                : repositories.findMonitoredRepositories(workspaceId).stream()
                        .filter(row ->
                                repositoryKeys.contains(row.getNameWithOwner()) && monitored.contains(row.getId()))
                        .map(RepositoryRepository.MonitoredRepositoryRow::getId)
                        .toList();
        Set<Long> repositoryIds = people.readableBy(workspaceId, candidates, accountId);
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
        var items = pullRequests.stream()
                .map(pr -> new ReviewSubject(
                        pr.getId(),
                        pr.getProviderId(),
                        pr.getAuthor() == null ? null : pr.getAuthor().getId()))
                .distinct()
                .toList();
        return reviewers(workItems, providers, items);
    }

    record ReviewSubject(long id, long providerId, @Nullable Long authorId) {}

    static Map<Long, List<ReviewerDTO>> reviewers(
            WorkItemQueryRepository workItems, IdentityProviderLookup providers, List<ReviewSubject> items) {
        if (items.isEmpty()) return Map.of();
        var ids = items.stream().map(ReviewSubject::id).collect(Collectors.toSet());
        var reviews = workItems.findStandingReviews(ids).stream()
                .collect(Collectors.groupingBy(StandingReview::getPullRequestId));
        var requests = workItems.findRequestedReviewers(ids).stream()
                .collect(Collectors.groupingBy(ReviewRequest::getPullRequestId));
        var instances = providers.requireByIds(
                items.stream().map(ReviewSubject::providerId).collect(Collectors.toSet()));
        Map<Long, List<ReviewerDTO>> reviewers = new HashMap<>();
        for (var item : items) {
            var instance = Objects.requireNonNull(instances.get(item.providerId()));
            reviewers.put(
                    item.id(),
                    reviewersOf(
                            item.authorId(),
                            reviews.getOrDefault(item.id(), List.of()),
                            requests.getOrDefault(item.id(), List.of()),
                            instance.type() == IdentityProviderType.GITLAB));
        }
        return reviewers;
    }

    /**
     * The reviewers besides the author, listed by {@link ReviewerState}, then by name.
     *
     * <ul>
     *   <li>GitHub lists only the reviewers it is waiting for, so a listed reviewer is REQUESTED.
     *   <li>GitLab keeps every reviewer listed and says where each review stands; asking a reviewer again sets
     *       them back to unreviewed, so that state is the reviewer's. Where GitLab stated none, a standing review
     *       is taken over the request.
     *   <li>Anyone else reviewing stands where their latest verdict left them, or their latest comment when they
     *       gave no verdict.
     * </ul>
     *
     * @param keepsReviewersListed whether the provider keeps a reviewer listed after they reviewed, as GitLab does
     */
    static List<ReviewerDTO> reviewersOf(
            @Nullable Long authorId,
            List<StandingReview> reviews,
            List<ReviewRequest> requests,
            boolean keepsReviewersListed) {
        Map<Long, ReviewerDTO> byUser = new HashMap<>();
        reviews.stream()
                .sorted(STANDING)
                .forEach(review -> byUser.put(
                        review.getReviewer().getId(), reviewer(review.getReviewer(), state(review.getState()))));
        for (ReviewRequest request : requests) {
            User user = request.getReviewer();
            ReviewState stated = request.getReviewState();
            if (stated != null) {
                byUser.put(user.getId(), reviewer(user, state(stated)));
            } else if (!keepsReviewersListed || !byUser.containsKey(user.getId())) {
                byUser.put(user.getId(), reviewer(user, ReviewerState.REQUESTED));
            }
        }
        if (authorId != null) {
            byUser.remove(authorId);
        }
        return byUser.values().stream().sorted(LISTED).toList();
    }

    private static ReviewerDTO reviewer(User user, ReviewerState state) {
        return new ReviewerDTO(Objects.requireNonNull(UserInfoDTO.fromUser(user)), state);
    }

    /** Where GitLab says a reviewer stands: not begun, begun but not submitted, or withdrawn is still requested. */
    private static ReviewerState state(ReviewState stated) {
        return switch (stated) {
            case UNREVIEWED, REVIEW_STARTED, UNAPPROVED -> ReviewerState.REQUESTED;
            case REVIEWED -> ReviewerState.COMMENTED;
            case APPROVED -> ReviewerState.APPROVED;
            case REQUESTED_CHANGES -> ReviewerState.CHANGES_REQUESTED;
        };
    }

    private static ReviewerState state(PullRequestReview.State verdict) {
        return switch (verdict) {
            case APPROVED -> ReviewerState.APPROVED;
            case CHANGES_REQUESTED -> ReviewerState.CHANGES_REQUESTED;
            default -> ReviewerState.COMMENTED;
        };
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
