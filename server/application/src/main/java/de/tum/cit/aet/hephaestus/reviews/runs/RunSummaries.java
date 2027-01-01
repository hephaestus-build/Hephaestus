package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWorkspaceDirectory;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess.Reviewed;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** The runs of one review and what each check of it closed with, for the pages of a review. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RunSummaries {
    private final ReviewRequestTransactions transactions;
    private final ReviewTargetRepository targets;
    private final RunHistoryRepository history;
    private final StandingWorkspaceAccess access;
    private final McpWorkspaceDirectory memberships;
    private final SavedTrialInputs trials;
    private final WorkReadAccess work;
    private final ReviewPracticeQueries practices;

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
            return new Summary(outcomes(workspace, id, null), rows);
        });
    }

    private boolean reads(Review review, long account) {
        var asked = Set.of(Reviewed.of(review));
        return work.readable(review.getWorkspaceId(), asked, account).containsAll(asked);
    }

    /** The owner trace supplies only the practices and results visible to this reader. A shared run stays closed. */
    public Summary ownSummary(Review review, long account, Set<Long> named, Set<UUID> visibleResults) {
        long ws = review.getWorkspaceId();
        if (review.getAudience() != ReviewAudience.PERSONAL || named.isEmpty() || !access.isMember(ws, account))
            return new Summary(List.of(), List.of());
        return transactions.readOfWorkspace(ws, () -> {
            var id = review.getId();
            var selected = targets.findByWorkspaceIdAndReviewIdOrderById(ws, id);
            if (selected.isEmpty() || !reads(review, account)) return new Summary(List.of(), List.of());
            var owned = RunReaders.ownedRuns(selected, account, named);
            var outcomes = outcomes(ws, id, account).stream()
                    .filter(row -> named.contains(row.practiceId()))
                    .filter(row -> row.checkId() == null || visibleResults.contains(row.checkId()))
                    .toList();
            var rows = history.page(ws, account, id, Integer.MAX_VALUE, 0, owned.toArray(UUID[]::new)).stream()
                    .filter(row -> owned.contains(row.run()))
                    .toList();
            return new Summary(outcomes, rows);
        });
    }

    /** Each check with the name that its practice version had. */
    private List<RunOutcomeDTO> outcomes(long workspace, UUID review, @Nullable Long person) {
        var rows = history.outcomes(workspace, review, person);
        var versions = practices.versions(
                workspace,
                rows.stream()
                        .map(RunHistoryRepository.Outcome::practiceVersionId)
                        .collect(Collectors.toSet()));
        return rows.stream()
                .map(row -> {
                    var version = versions.get(row.practiceVersionId());
                    return row.named(version == null ? null : version.name());
                })
                .toList();
    }
}
