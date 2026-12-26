package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Before erasure deletes reports, it keeps what is needed to find and scrub their issues on GitHub: the repository, the
 * installation, the marker and the issue number when known. None of it is person data.
 */
@Component
@RequiredArgsConstructor
public class CleanupRecords {
    /** A write that an action may still make reaches GitHub within its lease. */
    private static final Duration AFTER_A_WRITE = ActionExecutor.LEASE.plusSeconds(60);

    private final ProductFeedbackFilingRepository filings;
    private final ProductFeedbackCleanupRepository cleanups;
    private final DestinationSettings destinations;
    private final FileIssueQueue queue;
    private final Clock clock;

    void keepFor(List<ProductFeedbackFiling> erased) {
        Instant now = clock.instant();
        for (ProductFeedbackFiling filing : erased) {
            keepPromotion(filing, now);
            keepPredecessor(filing, now);
            // Any report a write may have reached GitHub for: filed, filing now, or stopped after an attempt.
            boolean mayExist = filing.getState() == FilingState.FILED
                    || filing.getState() == FilingState.FILING
                    || (filing.getState() == FilingState.STOPPED && filing.getFirstAttemptAt() != null);
            if (!mayExist || filing.getRepositoryId() == null || filing.getInstallationId() == null) continue;
            var record = new ProductFeedbackCleanup(
                    Objects.requireNonNull(filing.getRepository()),
                    filing.getRepositoryId(),
                    filing.getInstallationId(),
                    // A published issue carries its own promotion marker; the report's marker would find its old
                    // private issue.
                    filing.issueMarker(),
                    filing.getIssueNumber(),
                    filing.publicRoute(),
                    filing.getFirstAttemptAt() == null ? now.minusSeconds(3600) : filing.getFirstAttemptAt(),
                    now);
            record.setIssueNodeId(filing.getIssueNodeId());
            // The report's file_issue action may still be writing; reconcile only after its lease has passed.
            keep(record, filing.getState() == FilingState.FILING ? AFTER_A_WRITE : Duration.ZERO);
        }
    }

    /**
     * A promotion that froze its recipient may have created a public issue, so that issue needs its own record. An
     * attempt before this release created it under the report's earlier marker, so that marker gets a record too. Each
     * record whose issue was never created ends without a step.
     *
     * <p>A restore can lose a publication of a private issue that happened after the backup. So a private issue with no
     * recorded promotion gets the same records in the public destination. Erasure never reads GitHub, so these records
     * name the repository only, and the scrub resolves its ids.
     */
    private void keepPromotion(ProductFeedbackFiling filing, Instant now) {
        // A promotion needs the private issue that it publishes from, so a filing without one created nothing.
        if (filing.getIssueNodeId() == null) return;
        String repository = filing.getPromotionRepository();
        Long repositoryId = filing.getPromotionRepositoryId();
        Long installationId = filing.getPromotionInstallationId();
        Instant requested = filing.getPublishRequestedAt();
        if (repository != null && repositoryId != null && installationId != null && requested != null) {
            keepPromotion(filing, repository, repositoryId, installationId, requested.minusSeconds(60), now);
            return;
        }
        String publicRepository = destinations.current().getPublicRepository();
        if (filing.getRoute() != FilingRoute.PRIVATE || publicRepository == null) return;
        Instant first = filing.getFirstAttemptAt();
        keepPromotion(filing, publicRepository, null, null, first == null ? now.minusSeconds(3600) : first, now);
    }

    private void keepPromotion(
            ProductFeedbackFiling filing,
            String repository,
            @Nullable Long repositoryId,
            @Nullable Long installationId,
            Instant since,
            Instant now) {
        for (UUID marker : markers(filing.getFeedbackId(), filing.promotionMarker())) {
            var record = new ProductFeedbackCleanup(
                    repository, repositoryId, installationId, marker, null, true, since, now);
            // The /publish action may still be writing; reconcile only after its lease has passed.
            keep(record, AFTER_A_WRITE);
        }
    }

    /**
     * Keeps the promotion records of a report's private issue that a scrub found by the report's marker. The backup can
     * hold the filing before that issue existed, so erasure could not derive the issue's promotion marker, and the issue
     * may have been published since. They name the public destination, as {@link #keepPromotion} does for a private
     * issue without a recorded promotion. A marker that a record already names gets no second record.
     */
    void keepPromotionsOfFound(UUID reportId, String issueNodeId, Instant since) {
        String publicRepository = destinations.current().getPublicRepository();
        if (publicRepository == null) return;
        Instant now = clock.instant();
        for (UUID marker : markers(reportId, IssueRenderer.promotionMarker(reportId, issueNodeId))) {
            if (cleanups.existsByMarker(marker)) continue;
            // No action of the erased report still writes: the scrub of a filing in progress waited for its lease.
            keep(
                    new ProductFeedbackCleanup(publicRepository, null, null, marker, null, true, since, now),
                    Duration.ZERO);
        }
    }

    /**
     * Keeps the record of a private issue that the report had before a later publication. An issue that a record already
     * names gets no second record.
     */
    void keepEarlierIssue(
            ProductFeedbackIssues.Repository repository,
            UUID marker,
            ProductFeedbackIssues.Issue issue,
            Instant since,
            Instant erasedAt) {
        var record = new ProductFeedbackCleanup(
                repository.fullName(),
                repository.id(),
                repository.installationId(),
                marker,
                issue.number(),
                false,
                since,
                erasedAt);
        record.setIssueNodeId(issue.nodeId());
        if (cleanups.existsByRepositoryIdAndIssueNumberAndIdNot(repository.id(), issue.number(), record.getId()))
            return;
        keep(record, Duration.ZERO);
    }

    /** A promotion's marker, and the report's earlier one, which a promotion before this release used. */
    private static List<UUID> markers(UUID reportId, UUID promotionMarker) {
        return List.of(promotionMarker, IssueRenderer.earlierPromotionMarker(reportId));
    }

    /** The private issue that a promotion closed still holds the report's text. */
    private void keepPredecessor(ProductFeedbackFiling filing, Instant now) {
        String repository = filing.getPredecessorRepository();
        Long repositoryId = filing.getPredecessorRepositoryId();
        Long installationId = filing.getPredecessorInstallationId();
        Long number = filing.getPredecessorIssueNumber();
        Instant first = filing.getFirstAttemptAt();
        if (repository == null || repositoryId == null || installationId == null || number == null) return;
        var record = new ProductFeedbackCleanup(
                repository,
                repositoryId,
                installationId,
                filing.getFeedbackId(),
                number,
                false,
                first == null ? now.minusSeconds(3600) : first,
                now);
        record.setIssueNodeId(filing.getPredecessorIssueNodeId());
        keep(record, Duration.ZERO);
    }

    /** Keeps a record and queues its scrub, which a maintainer takes over after {@link CleanupService#MANUAL_AFTER}. */
    private void keep(ProductFeedbackCleanup record, Duration delay) {
        cleanups.save(record);
        queue.cleanup(record.getId(), delay, record.getCreatedAt().plus(CleanupService.MANUAL_AFTER));
    }

    /** Keeps the cleanup records of an account's reports; call it in the transaction that deletes them. */
    public void keepForAccount(long accountId) {
        keepFor(filings.lockAllByAccount(accountId));
    }

    void keepForWorkspace(long workspaceId) {
        keepFor(filings.lockAllByWorkspace(workspaceId));
    }
}
