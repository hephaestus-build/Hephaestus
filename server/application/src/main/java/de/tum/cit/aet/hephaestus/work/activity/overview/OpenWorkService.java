package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderText;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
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
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer.ReviewState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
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
            .thenComparing(reviewer -> reviewer.user().displayName(), ActivityScopeResolver.NAMES)
            .thenComparing(reviewer -> reviewer.user().login(), ActivityScopeResolver.NAMES);

    private final WorkItemQueryRepository workItems;
    private final ActivityScopeResolver scopes;
    private final RepositoryReadAccess access;
    private final RepositorySources sources;
    private final IdentityProviderLookup providers;
    private final ScmReferences references;

    /** The signed-in member's open work from repositories their account may read (ADR 0093 decision 1). */
    // One snapshot: which repositories the reader may read and their open work must come from the same commit.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OpenWorkDTO openWork(
            long workspaceId, @Nullable Long currentActor, long accountId, @Nullable String source) {
        var grants = access.features(workspaceId, accountId);
        var connections = grants.keySet().stream().map(Source::connectionId).collect(Collectors.toSet());
        var providersByConnection = sources.providerIds(workspaceId);
        long userId;
        long connectionId;
        if (source != null) {
            connectionId = connections.stream()
                    .filter(id -> id.toString().equals(source) && providersByConnection.containsKey(id))
                    .findFirst()
                    .orElseThrow(() -> new EntityNotFoundException("Repository", source));
            userId = scopes.ownActor(Objects.requireNonNull(providersByConnection.get(connectionId)));
        } else {
            userId = Objects.requireNonNull(currentActor);
            long providerId = scopes.providerOf(userId);
            var connection = connections.stream()
                    .filter(id -> Objects.equals(providersByConnection.get(id), providerId))
                    .min(Comparator.comparing(Object::toString));
            if (connection.isEmpty()) {
                var none = new WorkItemListDTO(List.of(), false);
                return new OpenWorkDTO(userId, none, none, none, none);
            }
            connectionId = connection.orElseThrow();
        }
        var requests = repositories(grants, connectionId, Feature.CHANGES);
        var issues = repositories(grants, connectionId, Feature.ISSUES);
        var page = references.page(workspaceId).onConnection(connectionId);
        return read(workspaceId, connectionId, requests, issues, userId, page);
    }

    private static Set<Long> repositories(Map<Source, Set<Feature>> grants, long connectionId, Feature feature) {
        return grants.entrySet().stream()
                .filter(entry -> entry.getKey().connectionId() == connectionId
                        && entry.getValue().contains(feature))
                .map(entry -> entry.getKey().repositoryId())
                .collect(Collectors.toSet());
    }

    OpenWorkDTO read(
            long workspaceId,
            long connectionId,
            Set<Long> repositoryIds,
            Set<Long> issues,
            long userId,
            ScmReferences.Page page) {
        Pageable first = PageRequest.ofSize(LIMIT);
        Set<Long> teamIds = scopes.memberTeams(workspaceId, connectionId, userId).stream()
                .map(Team::getId)
                .collect(Collectors.toSet());
        Slice<PullRequest> reviewRequests =
                workItems.findReviewRequests(workspaceId, connectionId, repositoryIds, userId, first);
        Slice<PullRequest> teamReviewRequests = teamIds.isEmpty()
                ? new SliceImpl<>(List.of())
                : workItems.findTeamReviewRequests(workspaceId, connectionId, repositoryIds, userId, teamIds, first);
        Slice<PullRequest> pullRequests =
                workItems.findOpenPullRequests(workspaceId, connectionId, repositoryIds, userId, first);
        Map<Long, List<ReviewerDTO>> reviewers = reviewers(
                page,
                Stream.of(reviewRequests, teamReviewRequests, pullRequests)
                        .flatMap(slice -> slice.getContent().stream())
                        .toList());
        Map<Long, List<TeamRefDTO>> requestedTeams = requestedTeams(teamReviewRequests.getContent(), teamIds, page);
        return new OpenWorkDTO(
                userId,
                list(page, reviewRequests, reviewers, Map.of()),
                list(page, teamReviewRequests, reviewers, requestedTeams),
                list(page, pullRequests, reviewers, Map.of()),
                list(
                        page,
                        workItems.findAssignedIssues(workspaceId, connectionId, issues, userId, first),
                        Map.of(),
                        Map.of()));
    }

    private Map<Long, List<TeamRefDTO>> requestedTeams(
            List<PullRequest> pullRequests, Set<Long> teamIds, ScmReferences.Page page) {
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
                                        request -> new TeamRefDTO(
                                                request.getTeamId(),
                                                page.team(
                                                        request.getProviderId(),
                                                        request.getTeamId(),
                                                        request.getTeamName(),
                                                        null),
                                                request.getRequestedAt(),
                                                UserInfoDTO.fromUser(request.getRequestedBy(), page)),
                                        Collectors.toList()),
                                teams -> teams.stream()
                                        .sorted(Comparator.comparing(
                                                team -> ProviderText.write(team.reference(), ProviderText.Detail.SHORT),
                                                ActivityScopeResolver.NAMES))
                                        .toList())));
    }

    private Map<Long, List<ReviewerDTO>> reviewers(ScmReferences.Page page, List<PullRequest> pullRequests) {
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
                    reviewersOf(
                            page,
                            pullRequest.getAuthor(),
                            reviews.getOrDefault(pullRequest.getId(), List.of()),
                            requests.getOrDefault(pullRequest.getId(), List.of()),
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
    public static List<ReviewerDTO> reviewersOf(
            ScmReferences.Page page,
            @Nullable User author,
            List<StandingReview> reviews,
            List<ReviewRequest> requests,
            boolean keepsReviewersListed) {
        Map<Long, ReviewerDTO> byUser = new HashMap<>();
        reviews.stream()
                .sorted(STANDING)
                .forEach(review -> byUser.put(
                        review.getReviewer().getId(),
                        reviewer(page, review.getReviewer(), state(review.getState()), null)));
        for (ReviewRequest request : requests) {
            User user = request.getReviewer();
            ReviewState stated = request.getReviewState();
            var prior = byUser.get(user.getId());
            ReviewerState current = ReviewerState.REQUESTED;
            if (stated != null) {
                current = state(stated);
            } else if (keepsReviewersListed && prior != null) {
                current = prior.state();
            }
            byUser.put(user.getId(), reviewer(page, user, current, request));
        }
        if (author != null) {
            byUser.remove(author.getId());
        }
        return byUser.values().stream().sorted(LISTED).toList();
    }

    private static ReviewerDTO reviewer(
            ScmReferences.Page page, User user, ReviewerState state, @Nullable ReviewRequest request) {
        return new ReviewerDTO(
                Objects.requireNonNull(UserInfoDTO.fromUser(user, page)),
                state,
                request == null ? null : request.getRequestedAt(),
                request == null ? null : UserInfoDTO.fromUser(request.getRequestedBy(), page));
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
            ScmReferences.Page page,
            Slice<? extends Issue> work,
            Map<Long, List<ReviewerDTO>> reviewers,
            Map<Long, List<TeamRefDTO>> requestedTeams) {
        return new WorkItemListDTO(
                work.getContent().stream()
                        .map(item -> WorkItemDTO.from(
                                item, page, reviewers.get(item.getId()), requestedTeams.get(item.getId())))
                        .toList(),
                work.hasNext());
    }
}
