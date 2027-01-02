package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess.Reviewed;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/** The runs of one review and what each check of it closed with, for the pages of a review. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RunSummaries {
    private final ReviewRequestTransactions transactions;
    private final RunReaders readers;
    private final RunHistoryRepository history;
    private final StandingWorkspaceAccess access;
    private final McpWorkspaceDirectory memberships;
    private final SavedTrialInputs trials;
    private final WorkReadAccess work;
    private final LearningEntries learning;

    @NamedInterface(name = "run-records", propagate = false)
    public record Summary(List<RunOutcomeDTO> outcomes, List<RunSummaryDTO> runs) {}

    /** The review already passed the page's audience check. Never expose a person's checks here. */
    public Summary summary(Review review, long account) {
        long workspace = review.getWorkspaceId();
        if (review.getAudience() != ReviewAudience.OPERATIONAL
                || !memberships.hasAdminMembership(account, workspace)
                || (review.getKind() == ReviewKind.TRIAL
                        && (!Objects.equals(review.getRequestedById(), account) || !trials.available(review))))
            return new Summary(List.of(), List.of());
        return transactions.readOfWorkspace(workspace, () -> {
            var id = review.getId();
            var rows = history.page(workspace, account, id, 100, 0, new UUID[0]);
            if (rows.isEmpty() || !reads(review, account)) return new Summary(List.of(), List.of());
            return new Summary(review.getKind() == ReviewKind.TRIAL ? outcomes(workspace, id) : List.of(), rows);
        });
    }

    private boolean reads(Review review, long account) {
        var asked = Set.of(Reviewed.of(review));
        return work.readable(review.getWorkspaceId(), asked, account).containsAll(asked);
    }

    /** @param involved whether the review is about the work of this person. Runs that read about others stay closed. */
    public Summary ownSummary(Review review, long account, boolean involved) {
        long ws = review.getWorkspaceId();
        if (review.getAudience() != ReviewAudience.PERSONAL || !involved || !access.isMember(ws, account))
            return new Summary(List.of(), List.of());
        return transactions.readOfWorkspace(ws, () -> {
            if (!readers.isAlone(review, account) || !reads(review, account)) return new Summary(List.of(), List.of());
            var id = review.getId();
            var own = history.ofReview(ws, id).toArray(UUID[]::new);
            return new Summary(List.of(), history.page(ws, account, id, Integer.MAX_VALUE, 0, own));
        });
    }

    /** What each practice of a trial closed with, with the name that its version had. */
    private List<RunOutcomeDTO> outcomes(long workspace, UUID review) {
        var rows = history.outcomes(workspace, review);
        var versions = learning.versions(
                workspace,
                rows.stream()
                        .map(RunHistoryRepository.Outcome::practiceVersionId)
                        .collect(Collectors.toSet()));
        return rows.stream()
                .map(row -> {
                    var version = versions.get(row.practiceVersionId());
                    return row.named(
                            version != null
                                            && version.type() == LearningType.PRACTICE
                                            && version.entryId() == row.practiceId()
                                    ? version.name()
                                    : null);
                })
                .toList();
    }
}
