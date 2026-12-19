package de.tum.cit.aet.hephaestus.reviews.practices.review.setup;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.framework.ScanScopes;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewedByKind;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.practices.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SetupReviewRequest;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.setup.ReviewSetupRepository;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.setup.ReviewSetupRepository.SetupForRequest;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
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
    private final PracticeRepository practices;

    private record Setup(SetupForRequest setup, SetupPractices selected) {
        List<Long> practiceIds() {
            return selected.reviewed().stream().map(SetupPractice::id).toList();
        }
    }

    /** A practice that a request through its setup reviews, with the version it reviews. */
    record SetupPractice(long id, long versionId) {}

    /**
     * @param reviewed the practices that Hephaestus reviews now, in id order
     * @param stopped the slugs of the practices that people or nobody review now, in slug order
     */
    record SetupPractices(List<SetupPractice> reviewed, List<String> stopped) {}

    /**
     * What a request through the setup reviews: its practices that Hephaestus reviews now. A practice that an admin set
     * to people or nobody stays in the setup and is skipped, so that setting it back to Hephaestus restores it. Every
     * other check of the review gate stays as strict. Call it in a read transaction.
     */
    SetupPractices practicesOf(long workspaceId, UUID setupId) {
        var reviewed = new ArrayList<SetupPractice>();
        var stopped = new ArrayList<String>();
        practices.findByWorkspaceIdAndIdIn(workspaceId, setups.findPracticeIds(workspaceId, setupId)).stream()
                .sorted(Comparator.comparing(Practice::getId))
                .forEach(practice -> {
                    if (reviewedByHephaestus(practice))
                        reviewed.add(new SetupPractice(
                                practice.getId(),
                                Objects.requireNonNull(
                                        practice.getCurrentVersion().getId())));
                    else stopped.add(practice.getSlug());
                });
        return new SetupPractices(
                List.copyOf(reviewed), stopped.stream().sorted().toList());
    }

    private boolean reviewedByHephaestus(Practice practice) {
        return json.convertValue(practice.getCurrentVersion().getDefinition(), PracticeDefinition.class)
                        .reviewedBy()
                        .by()
                == ReviewedByKind.HEPHAESTUS;
    }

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
                        .map(setup -> new Setup(setup, practicesOf(request.workspaceId(), request.setupId()))))
                // Missing, of another workspace, removed or turned off: the caller cannot tell them apart.
                .orElseThrow(() -> new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.SETUP_UNAVAILABLE, "This review setup does not exist."));
        var stopped = read.selected().stopped();
        if (read.practiceIds().isEmpty()) {
            if (stopped.isEmpty()) throw unsupported(ReviewRefusal.SETUP_SELECTS_NO_PRACTICE);
            // The detail names the practices that stopped; the label text, the same sentences without them.
            var refusal = unsupported(ReviewRefusal.SETUP_PRACTICES_STOPPED);
            refusal.getBody()
                    .setDetail("Hephaestus reviews none of the practices in this review setup now. People or nobody"
                            + " review " + String.join(", ", stopped) + ". To start one again, a workspace"
                            + " owner or admin opens it in Practice setup and sets Reviewed by to Hephaestus."
                            + " For a practice edited in the practice repository, change or restore its folder"
                            + " there and sync the repository, or choose Edit in Hephaestus on the practice"
                            + " first.");
            throw refusal;
        }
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
        if (setup.audience() != ReviewAudience.TEAM) throw unsupported(ReviewRefusal.SETUP_NOT_TEAM);
        long workspaceId = request.workspaceId();
        Long teamItem = versions.itemsOf(workspaceId, List.of(item.versionId())).get(item.versionId());
        if (teamItem == null) throw ineligible(ReviewRefusal.VERSION_NOT_AVAILABLE);
        UUID team =
                teams.teamOf(workspaceId, teamItem).orElseThrow(() -> ineligible(ReviewRefusal.VERSION_NOT_AVAILABLE));
        if (!transactions
                .read(() -> setups.findTeamIds(workspaceId, request.setupId()))
                .contains(team))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.SETUP_UNAVAILABLE, "This review setup does not exist.");
        var reviewed = items.findSource(workspaceId, setup.itemKind(), teamItem)
                .orElseThrow(() -> ineligible(ReviewRefusal.SETUP_OTHER_KIND));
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
        if (!scanScopes.contains(setup.itemKind())) throw ineligible(ReviewRefusal.SETUP_NOT_REPOSITORY);
        switch (setup.audience()) {
            case OPERATIONAL -> {}
            // Until the team audience check reads the team's members and its repositories.
            case TEAM -> throw unsupported(ReviewRefusal.TEAM_REPOSITORY_REVIEW_UNAVAILABLE);
            case PERSONAL -> throw unsupported(ReviewRefusal.PERSONAL_REPOSITORY_REVIEW);
        }
        var setupBudget = setup.budgetUsd();
        if (setupBudget == null) throw unsupported(ReviewRefusal.SETUP_WITHOUT_BUDGET);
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

    private static ReviewRequestRejected ineligible(ReviewRefusal refusal) {
        return new ReviewRequestRejected(ReviewRequestRejected.Reason.ITEM_INELIGIBLE, refusal);
    }

    private static ReviewRequestRejected unsupported(ReviewRefusal refusal) {
        return new ReviewRequestRejected(ReviewRequestRejected.Reason.SETUP_UNSUPPORTED, refusal);
    }
}
