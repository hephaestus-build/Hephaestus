package de.tum.cit.aet.hephaestus.reviews.review.setup;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.spi.SetupReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamReviewRequests;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.ReviewSetupRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * A member's request for the team's review of a submitted version (ADR 0165, ADR 0167 decision 1). It checks with plain
 * reads that the account may ask, then starts the review through the team's setup. Nothing stays locked between the
 * check and the review: a version that ends, or a team that is removed, in between is refused by the review's pin or
 * its insert.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamReviewRequestService implements TeamReviewRequests {
    private final ReviewSetupRepository setups;
    private final SubmittedVersions versions;
    private final TeamItems teamItems;
    private final ProjectTeamMembership memberships;
    private final TeamAiPermission teamAi;
    private final AccountDirectory accounts;
    private final ReviewRequestTransactions transactions;
    private final SetupReviewRequests requests;

    private record Checked(UUID setupId, UUID key) {}

    @Override
    public UUID request(long workspaceId, UUID teamId, long accountId, UUID versionId, @Nullable UUID expectedSetupId) {
        var checked = transactions.read(() -> check(workspaceId, teamId, accountId, versionId, expectedSetupId));
        try {
            return requests.request(new SetupReviewRequest(
                    workspaceId,
                    checked.setupId(),
                    new ReviewedItem.SubmittedVersion(versionId),
                    checked.key(),
                    accountId));
        } catch (ItemCaptureException unavailable) {
            // The version ended after the check: the team item source's pin refuses it.
            if (unavailable.code() == ItemCaptureCode.ITEM_REMOVED) throw ended(unavailable);
            throw unavailable;
        } catch (ReviewRequestRejected refusal) {
            // The setup was withdrawn or replaced after the check: the same answer as when it was gone before it.
            if (refusal.reason() == ReviewRequestRejected.Reason.SETUP_UNAVAILABLE)
                throw expectedSetupId == null ? noSetup(refusal) : notFound(refusal);
            throw refusal;
        }
    }

    private Checked check(
            long workspaceId, UUID teamId, long accountId, UUID versionId, @Nullable UUID expectedSetupId) {
        if (!accounts.find(accountId).map(AccountDirectory.AccountView::active).orElse(false)) throw notFound();
        if (!memberships.isCurrentMember(workspaceId, teamId, accountId)) throw notFound();
        Long teamItem = versions.itemsOf(workspaceId, List.of(versionId)).get(versionId);
        if (teamItem == null || !teamItems.teamOf(workspaceId, teamItem).equals(Optional.of(teamId))) throw notFound();
        var ref = new SubmittedVersions.Ref(teamItem, versionId);
        switch (versions.states(workspaceId, List.of(ref)).getOrDefault(ref, SubmittedVersions.State.UNKNOWN)) {
            case AVAILABLE -> {}
            case ENDED -> throw ended();
            case UNKNOWN -> throw notFound();
        }
        // The course's team AI rule (ADR 0165, P2), asked before any review, job or quota row exists.
        if (!teamAi.permitsTeamWork(workspaceId))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.TEAM_AI_NOT_PERMITTED);
        UUID setupId = setups.findStandingOfTeam(workspaceId, teamId).stream()
                .map(ReviewSetupRepository.Offered::getId)
                .findFirst()
                .filter(id -> expectedSetupId == null || id.equals(expectedSetupId))
                .orElseThrow(() -> expectedSetupId == null ? noSetup() : notFound());
        // The practices that the review runs, so that a failed review of them counts as a retry of this key.
        String practiceVersions = requests.practicesOf(workspaceId, setupId).reviewed().stream()
                .map(practice -> practice.id() + ":" + practice.versionId())
                .collect(Collectors.joining(","));
        long retries = setups.countRetriable(workspaceId, setupId, versionId.toString(), practiceVersions);
        return new Checked(setupId, SetupReviewRequest.teamKey(setupId, versionId, practiceVersions, retries));
    }

    /** One answer for everything the caller may not see, so that none of them can be told apart. */
    private static ResponseStatusException notFound() {
        return notFound(null);
    }

    /** The same answer for a refusal that came after the check; the cause stays out of the body. */
    private static ResponseStatusException notFound(@Nullable Throwable cause) {
        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "There is no version of a team project that you can ask a review for here.",
                cause);
    }

    /** Only a current member of the team gets this answer, about a version that they can read. */
    private static ResponseStatusException noSetup() {
        return noSetup(null);
    }

    private static ResponseStatusException noSetup(@Nullable Throwable cause) {
        return new ResponseStatusException(
                HttpStatus.NOT_FOUND, "Your team has no review setup now. Ask a workspace admin to offer one.", cause);
    }

    private static ReviewRequestRejected ended() {
        return ended(null);
    }

    private static ReviewRequestRejected ended(@Nullable Throwable cause) {
        return new ReviewRequestRejected(
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.VERSION_ENDED, null, cause);
    }
}
