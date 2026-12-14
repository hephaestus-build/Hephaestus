package de.tum.cit.aet.hephaestus.integration.scm.activity;

import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.scm.activity.WorkItemQueryRepository.ReviewRequest;
import de.tum.cit.aet.hephaestus.integration.scm.activity.WorkItemQueryRepository.StandingReview;
import de.tum.cit.aet.hephaestus.integration.scm.activity.WorkItemQueryRepository.TeamReviewRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.RequestedReviewer.ReviewState;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ActivityWorkItems;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class ActivityWorkItemsAdapter implements ActivityWorkItems {

    /**
     * Comments precede verdicts. An undated standing GitLab approval is the current approvedBy state,
     * so it takes precedence over dated history; the provider's stated reviewer state still wins.
     */
    private static final Comparator<StandingReview> STANDING = Comparator.comparing(
                    (StandingReview review) -> review.getState() != PullRequestReview.State.COMMENTED)
            .thenComparing(StandingReview::getSubmittedAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(StandingReview::getId);

    private final WorkItemQueryRepository workItems;
    private final UserRepository users;

    @Override
    @Transactional(readOnly = true)
    public OpenWork openWork(long workspaceId, long memberId, Set<Long> teamIds, int limit) {
        Pageable first = PageRequest.ofSize(limit);
        Slice<PullRequest> reviewRequests = workItems.findReviewRequests(workspaceId, memberId, first);
        Slice<PullRequest> teamReviewRequests = teamIds.isEmpty()
                ? new SliceImpl<>(List.of())
                : workItems.findTeamReviewRequests(workspaceId, memberId, teamIds, first);
        Slice<PullRequest> pullRequests = workItems.findOpenPullRequests(workspaceId, memberId, first);
        Map<Long, List<Reviewer>> reviewers = reviewers(Stream.of(reviewRequests, teamReviewRequests, pullRequests)
                .flatMap(slice -> slice.getContent().stream())
                .toList());
        Map<Long, List<TeamRequest>> requestedTeams = requestedTeams(teamReviewRequests.getContent(), teamIds);
        return new OpenWork(
                list(reviewRequests, reviewers, Map.of()),
                list(teamReviewRequests, reviewers, requestedTeams),
                list(pullRequests, reviewers, Map.of()),
                list(workItems.findAssignedIssues(workspaceId, memberId, first), Map.of(), Map.of()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkItem> available(Collection<Long> ids) {
        return ids.isEmpty()
                ? List.of()
                : workItems.findAllByIdIn(ids).stream()
                        .filter(work -> work.getDeletedAt() == null)
                        .map(ActivityWorkItemsAdapter::workItem)
                        .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<UserInfoDTO> people(Collection<Long> userIds) {
        return users.findAllById(userIds).stream()
                .map(user -> Objects.requireNonNull(UserInfoDTO.fromUser(user)))
                .toList();
    }

    private Map<Long, List<TeamRequest>> requestedTeams(List<PullRequest> pullRequests, Set<Long> teamIds) {
        if (pullRequests.isEmpty()) {
            return Map.of();
        }
        return workItems
                .findRequestedTeams(
                        pullRequests.stream().map(PullRequest::getId).toList(), teamIds)
                .stream()
                .collect(Collectors.groupingBy(
                        TeamReviewRequest::getPullRequestId,
                        Collectors.mapping(
                                request -> new TeamRequest(request.getTeamId(), request.getTeamName()),
                                Collectors.toList())));
    }

    /**
     * Each pull request's reviewers besides its author.
     *
     * <ul>
     *   <li>GitHub lists only the reviewers it is waiting for, so a listed reviewer is REQUESTED.
     *   <li>GitLab keeps every reviewer listed and says where each review stands; asking a reviewer again sets
     *       them back to unreviewed, so that state is the reviewer's. Where GitLab stated none, a standing review
     *       is taken over the request.
     *   <li>Anyone else reviewing stands where their latest verdict left them, or their latest comment when they
     *       gave no verdict.
     * </ul>
     */
    private Map<Long, List<Reviewer>> reviewers(List<PullRequest> pullRequests) {
        if (pullRequests.isEmpty()) {
            return Map.of();
        }
        Set<Long> ids = pullRequests.stream().map(PullRequest::getId).collect(Collectors.toSet());
        Map<Long, Map<Long, Reviewer>> reviewed = new HashMap<>();
        workItems.findStandingReviews(ids).stream()
                .sorted(STANDING)
                .forEach(review -> reviewed.computeIfAbsent(review.getPullRequestId(), id -> new HashMap<>())
                        .put(review.getReviewer().getId(), reviewer(review.getReviewer(), standing(review))));
        Map<Long, List<ReviewRequest>> requested = workItems.findRequestedReviewers(ids).stream()
                .collect(Collectors.groupingBy(ReviewRequest::getPullRequestId));
        Map<Long, List<Reviewer>> reviewers = new HashMap<>();
        for (PullRequest pullRequest : pullRequests) {
            Map<Long, Reviewer> byUser = new HashMap<>(reviewed.getOrDefault(pullRequest.getId(), Map.of()));
            for (ReviewRequest request : requested.getOrDefault(pullRequest.getId(), List.of())) {
                User user = request.getReviewer();
                ReviewState stated = request.getReviewState();
                boolean gitLab = request.getProviderType() == IdentityProviderType.GITLAB;
                if (stated != null) {
                    byUser.put(user.getId(), reviewer(user, standing(stated)));
                } else if (!gitLab || !byUser.containsKey(user.getId())) {
                    byUser.put(user.getId(), reviewer(user, Standing.REQUESTED));
                }
            }
            User author = pullRequest.getAuthor();
            if (author != null) {
                byUser.remove(author.getId());
            }
            reviewers.put(pullRequest.getId(), List.copyOf(byUser.values()));
        }
        return reviewers;
    }

    private static Reviewer reviewer(User user, Standing standing) {
        return new Reviewer(Objects.requireNonNull(UserInfoDTO.fromUser(user)), standing);
    }

    /** Where GitLab says a reviewer stands: not begun, begun but not submitted, or withdrawn is still requested. */
    private static Standing standing(ReviewState stated) {
        return switch (stated) {
            case UNREVIEWED, REVIEW_STARTED, UNAPPROVED -> Standing.REQUESTED;
            case REVIEWED -> Standing.COMMENTED;
            case APPROVED -> Standing.APPROVED;
            case REQUESTED_CHANGES -> Standing.CHANGES_REQUESTED;
        };
    }

    private static Standing standing(StandingReview review) {
        return switch (review.getState()) {
            case APPROVED -> Standing.APPROVED;
            case CHANGES_REQUESTED -> Standing.CHANGES_REQUESTED;
            default -> Standing.COMMENTED;
        };
    }

    private static OpenList list(
            Slice<? extends Issue> work,
            Map<Long, List<Reviewer>> reviewers,
            Map<Long, List<TeamRequest>> requestedTeams) {
        return new OpenList(
                work.getContent().stream()
                        .map(item -> new OpenItem(
                                workItem(item), reviewers.get(item.getId()), requestedTeams.get(item.getId())))
                        .toList(),
                work.hasNext());
    }

    private static WorkItem workItem(Issue work) {
        // SINGLE_TABLE: a proxy of Issue is never instanceof PullRequest, even when the row is one.
        if (Hibernate.unproxy(work) instanceof PullRequest pullRequest) {
            // A check state observed for an earlier head says nothing about the current one.
            boolean checksCurrent = pullRequest.getHeadCheckSha() != null
                    && Objects.equals(pullRequest.getHeadCheckSha(), pullRequest.getHeadRefOid());
            return new WorkItem(
                    pullRequest.getId(),
                    true,
                    pullRequest.getNumber(),
                    pullRequest.getTitle(),
                    pullRequest.getState(),
                    pullRequest.isDraft(),
                    pullRequest.getReviewDecision(),
                    checksCurrent ? pullRequest.getHeadCheckState() : null,
                    pullRequest.getHtmlUrl(),
                    RepositoryInfoDTO.fromRepositoryWithoutLabels(pullRequest.getRepository()),
                    UserInfoDTO.fromUser(pullRequest.getAuthor()),
                    pullRequest.getCreatedAt(),
                    pullRequest.getUpdatedAt());
        }
        return new WorkItem(
                work.getId(),
                false,
                work.getNumber(),
                work.getTitle(),
                work.getState(),
                false,
                null,
                null,
                work.getHtmlUrl(),
                RepositoryInfoDTO.fromRepositoryWithoutLabels(work.getRepository()),
                UserInfoDTO.fromUser(work.getAuthor()),
                work.getCreatedAt(),
                work.getUpdatedAt());
    }
}
