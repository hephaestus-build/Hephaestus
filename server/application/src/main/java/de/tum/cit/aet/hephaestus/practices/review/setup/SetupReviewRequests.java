package de.tum.cit.aet.hephaestus.practices.review.setup;

import de.tum.cit.aet.hephaestus.integration.core.framework.ScanScopes;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.practices.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.practices.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.practices.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.practices.review.setup.ReviewSetupRepository.SetupForRequest;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewService;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.practices.spi.SetupReviewRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Starts a review from a review setup (ADR 0167 decision 1). The setup gives the practices, the budget and the
 * audience, and the review request of every review records it, with its checks of the key, the branch and the commit.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SetupReviewRequests {
    private final ReviewSetupRepository setups;
    private final SubmittedVersions versions;
    private final TeamItems teams;
    private final ItemIndexService items;
    private final ReviewRequestTransactions transactions;
    private final ReviewService reviews;
    private final JsonMapper json;
    private final ScanScopes scanScopes;

    private record Setup(SetupForRequest setup, List<Long> practiceIds) {}

    /**
     * Not transactional: the review request pins the repository, which fetches its mirror, outside any transaction.
     *
     * @return the new review, or the review that the request key already started
     */
    public UUID request(SetupReviewRequest request) {
        return request(request, null);
    }

    /**
     * As {@link #request(SetupReviewRequest)}, with at most {@code budgetCapUsd} of the setup's budget: what a schedule
     * has left of the budget that its reviews of one due time share.
     */
    public UUID request(SetupReviewRequest request, @Nullable BigDecimal budgetCapUsd) {
        var read = transactions
                .read(() -> setups.findForRequest(request.workspaceId(), request.setupId())
                        .filter(setup -> setup.enabled() && setup.removedAt() == null)
                        .map(setup ->
                                new Setup(setup, setups.findPracticeIds(request.workspaceId(), request.setupId()))))
                // Missing, of another workspace, removed or turned off: the caller cannot tell them apart.
                .orElseThrow(() -> new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.SETUP_UNAVAILABLE, "This review setup does not exist."));
        if (read.practiceIds().isEmpty()) throw unsupported("This review setup selects no practice.");
        return switch (request.item()) {
            case ReviewedItem.RepositoryCommit item ->
                reviews.request(repositoryCommit(request, read, item, budgetCapUsd));
            case ReviewedItem.SubmittedVersion item -> reviews.request(submittedVersion(request, read, item));
        };
    }

    /**
     * A team's review of a version that it submitted. The setup must name the version's team; the version is pinned as
     * it was submitted, and the review is the team's. It needs no budget of its own: the workspace's budget pays.
     */
    private ReviewRequest submittedVersion(SetupReviewRequest request, Setup read, ReviewedItem.SubmittedVersion item) {
        var setup = read.setup();
        if (setup.audience() != ReviewAudience.TEAM)
            throw unsupported("Only a team's review setup reviews a version that a team submitted.");
        long workspaceId = request.workspaceId();
        Long teamItem = versions.itemsOf(workspaceId, List.of(item.versionId())).get(item.versionId());
        if (teamItem == null) throw ineligible("This version is not available for review.");
        UUID team = teams.teamOf(workspaceId, teamItem)
                .orElseThrow(() -> ineligible("This version is not available for review."));
        if (!transactions
                .read(() -> setups.findTeamIds(workspaceId, request.setupId()))
                .contains(team))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.SETUP_UNAVAILABLE, "This review setup does not exist.");
        var reviewed = items.findSource(workspaceId, setup.itemKind(), teamItem)
                .orElseThrow(() -> ineligible("This review setup does not review this kind of work."));
        return ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(reviewed.itemId())
                .kind(ReviewKind.ITEM)
                .version(new ItemVersion(item.versionId().toString(), null))
                .origin(request.origin())
                .requestedById(request.requestedBy())
                .requestKey(request.requestKey())
                .requestDigest(digest(request.setupId(), item))
                .practiceIds(read.practiceIds())
                .reuse(true)
                .setupId(request.setupId())
                .audience(ReviewAudience.TEAM)
                .audienceTeamId(team)
                .build();
    }

    private ReviewRequest repositoryCommit(
            SetupReviewRequest request,
            Setup read,
            ReviewedItem.RepositoryCommit item,
            @Nullable BigDecimal budgetCapUsd) {
        var setup = read.setup();
        if (!scanScopes.contains(setup.itemKind()))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, "This review setup does not review a repository.");
        switch (setup.audience()) {
            case OPERATIONAL -> {}
            // Until the team audience check reads the team's members and its repositories.
            case TEAM -> throw unsupported("A team review of a repository is not available yet.");
            case PERSONAL -> throw unsupported("A review of a repository is for the workspace admins, not one person.");
        }
        var setupBudget = setup.budgetUsd();
        if (setupBudget == null)
            throw unsupported("This review setup has no budget, which a review of a repository needs.");
        var budget = budgetCapUsd == null ? setupBudget : setupBudget.min(budgetCapUsd);
        // A request with no commit pins the head; with a commit, the planner refuses one that is not the head.
        return ReviewRequest.builder()
                .workspaceId(request.workspaceId())
                .itemId(item.repositoryItemId())
                .kind(ReviewKind.SCAN)
                .origin(request.origin())
                .requestedById(request.requestedBy())
                .budgetUsd(budget)
                .requestKey(request.requestKey())
                .requestDigest(digest(request.setupId(), item))
                .practiceIds(read.practiceIds())
                .reuse(true)
                .scanRef(item.ref())
                .expectedVersion(item.commit())
                .setupId(request.setupId())
                .audience(setup.audience())
                .build();
    }

    /** What the request key stands for: another input with the same key is refused. */
    private String digest(UUID setupId, ReviewedItem.RepositoryCommit item) {
        var body = json.createObjectNode();
        body.put("setupId", setupId.toString());
        body.put("repositoryItemId", Long.toString(item.repositoryItemId()));
        body.put("ref", item.ref());
        body.put("commit", item.commit());
        return ProblemComparison.sha256(json.writeValueAsString(body));
    }

    /** What the request key of a team's review stands for. */
    private String digest(UUID setupId, ReviewedItem.SubmittedVersion item) {
        var body = json.createObjectNode();
        body.put("setupId", setupId.toString());
        body.put("versionId", item.versionId().toString());
        return ProblemComparison.sha256(json.writeValueAsString(body));
    }

    private static ReviewRequestRejected ineligible(String message) {
        return new ReviewRequestRejected(ReviewRequestRejected.Reason.ITEM_INELIGIBLE, message);
    }

    private static ReviewRequestRejected unsupported(String message) {
        return new ReviewRequestRejected(ReviewRequestRejected.Reason.SETUP_UNSUPPORTED, message);
    }
}
