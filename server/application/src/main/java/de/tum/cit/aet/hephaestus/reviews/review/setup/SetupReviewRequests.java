package de.tum.cit.aet.hephaestus.reviews.review.setup;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewedByKind;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.spi.SetupReviewRequest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.registry.ScanScopes;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.ReviewSetupRepository;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.ReviewSetupRepository.SetupForRequest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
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
    private final ReviewPracticeQueries practices;

    private record Setup(SetupForRequest setup, SetupPractices selected) {
        List<Long> practiceIds() {
            return selected.reviewed().stream().map(SetupPractice::id).toList();
        }
    }

    /** A practice that a request through its setup reviews, with the version it reviews. */
    record SetupPractice(long id, long versionId) {}

    /**
     * @param reviewed the practices that Hephaestus reviews now, in id order
     * @param stopped the slugs of the practices that an admin stopped, in slug order
     * @param unreviewed the slugs of the other practices that people or nobody review now, in slug order
     */
    record SetupPractices(List<SetupPractice> reviewed, List<String> stopped, List<String> unreviewed) {}

    /**
     * What a request through the setup reviews: its practices that Hephaestus reviews now. A practice that an admin stopped
     * or set to people or nobody stays in the setup and is skipped, so that a resume or setting it back to Hephaestus
     * restores it. Every other check of the review gate stays as strict. Call it in a read transaction.
     */
    SetupPractices practicesOf(long workspaceId, UUID setupId) {
        var reviewed = new ArrayList<SetupPractice>();
        var stopped = new ArrayList<String>();
        var unreviewed = new ArrayList<String>();
        practices.inUseById(workspaceId, Set.copyOf(setups.findPracticeIds(workspaceId, setupId))).values().stream()
                .sorted(Comparator.comparingLong(PracticeFacts::id))
                .forEach(practice -> {
                    if (practice.stopped()) stopped.add(practice.slug());
                    else if (reviewedByHephaestus(practice))
                        reviewed.add(new SetupPractice(
                                practice.id(), practice.current().id()));
                    else unreviewed.add(practice.slug());
                });
        return new SetupPractices(
                List.copyOf(reviewed),
                stopped.stream().sorted().toList(),
                unreviewed.stream().sorted().toList());
    }

    private boolean reviewedByHephaestus(PracticeFacts practice) {
        return json.convertValue(practice.current().definition(), PracticeDefinition.class)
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
        var read = transactions
                .read(() -> setups.findForRequest(request.workspaceId(), request.setupId())
                        .filter(setup -> setup.enabled() && setup.removedAt() == null)
                        .map(setup -> new Setup(setup, practicesOf(request.workspaceId(), request.setupId()))))
                // Missing, of another workspace, removed or turned off: the caller cannot tell them apart.
                .orElseThrow(() -> new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.SETUP_UNAVAILABLE, "This review setup does not exist."));
        var stopped = read.selected().stopped();
        var unreviewed = read.selected().unreviewed();
        if (read.practiceIds().isEmpty()) {
            if (stopped.isEmpty() && unreviewed.isEmpty()) throw unsupported(ReviewRefusal.SETUP_SELECTS_NO_PRACTICE);
            // The detail names the practices; the label text, the same sentences without them.
            var refusal = unsupported(ReviewRefusal.SETUP_PRACTICES_STOPPED);
            var detail = new StringBuilder("Hephaestus reviews none of the practices in this review setup now.");
            if (!stopped.isEmpty())
                detail.append(" Stopped: ")
                        .append(String.join(", ", stopped))
                        .append(". A workspace owner or admin can resume one in Practice setup.");
            if (!unreviewed.isEmpty())
                detail.append(" People or nobody review ")
                        .append(String.join(", ", unreviewed))
                        .append(". To start one again, a workspace owner or admin opens it in Practice setup and sets"
                                + " Reviewed by to Hephaestus. For a practice edited in the practice repository,"
                                + " change or restore its folder there and sync the repository, or choose Edit in"
                                + " Hephaestus on the practice first.");
            refusal.getBody().setDetail(detail.toString());
            throw refusal;
        }
        return switch (request.item()) {
            case ReviewedItem.RepositoryCommit item -> reviews.request(repositoryCommit(request, read, item));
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
                .origin(ReviewOrigin.REQUEST)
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

    private ReviewRequest repositoryCommit(SetupReviewRequest request, Setup read, ReviewedItem.RepositoryCommit item) {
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
        // A request with no commit pins the head; with a commit, the planner refuses one that is not the head.
        return ReviewRequest.builder()
                .workspaceId(request.workspaceId())
                .itemId(item.repositoryItemId())
                .kind(ReviewKind.SCAN)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(request.requestedBy())
                .budgetUsd(setupBudget)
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
