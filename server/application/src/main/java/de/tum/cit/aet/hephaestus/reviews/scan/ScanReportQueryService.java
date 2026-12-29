package de.tum.cit.aet.hephaestus.reviews.scan;

import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportRepository;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.RepositoryReviewHistoryDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.RepositoryReviewHistoryDTO.LastRepositoryReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanAvailabilityDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanReportDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
public class ScanReportQueryService {
    private final ScanReportService reports;
    private final ProductReferenceQuery references;
    private final WorkReadAccess access;
    private final ScanReportRepository rows;
    private final ReviewRuntimeQuery runtime;

    public RepositoryReviewHistoryDTO history(long workspaceId, long repositoryItemId) {
        var last = rows.lastScan(workspaceId, repositoryItemId).orElse(null);
        if (last == null) return new RepositoryReviewHistoryDTO(null);
        Long files = last.getFiles();
        if (files == null && !last.getExpired()) {
            files = rows.counts(workspaceId, last.getId(), null).getFiles();
        }
        var usage = runtime.usage(workspaceId, last.getId());
        return new RepositoryReviewHistoryDTO(new LastRepositoryReviewDTO(
                last.getCreatedAt(),
                ReviewStatus.valueOf(last.getStatus()),
                files,
                usage.attempts().isEmpty() ? null : ReviewCostDTO.from(usage)));
    }

    public ScanReportDTO report(long workspaceId, UUID id) {
        var review = reports.requireShown(workspaceId, id);
        var recorded = reports.recorded(review);
        var expired = reports.expired(review);
        int withheld = expired ? 0 : reports.withheldProofPairs(review, null);
        return new ScanReportDTO(
                review.getId(),
                review.getStatus(),
                review.getChecks().path("ref").asString(),
                requester(review),
                Objects.requireNonNull(review.getBudgetUsd()).toPlainString(),
                recorded.listingComplete(),
                recorded.baselineScanId(),
                recorded.comparison(),
                review.getStatus().isTerminal() ? recorded.recordedCounts() : null,
                reports.currentCounts(review),
                recorded.problemChanges(),
                recorded.practices().stream()
                        .map(p -> reports.currentPractice(review, p))
                        .toList(),
                recorded.withheldReasons(),
                recorded.notReviewedReasons(),
                recorded.removalGuard(),
                reports.exclusions(review),
                new ScanAvailabilityDTO(
                        expired,
                        reports.expiresAt(review),
                        expired ? 0 : withheld + recorded.redactedProofPairs(),
                        expired
                                ? recorded.expiredProofPairs() == 0
                                        ? recorded.recordedCounts().reviewed()
                                        : recorded.expiredProofPairs()
                                : 0));
    }

    /** Where the provider shows the repository, or null when its source is gone. */
    public @Nullable String repositoryUrl(Review review) {
        return Objects.requireNonNull(references
                        .items(review.getWorkspaceId(), List.of(review.getItemId()))
                        .get(review.getItemId()))
                .url();
    }

    public void requireRepositoryAccess(Review review, long accountId) {
        if (!access.permits(review.getWorkspaceId(), review.getItemId(), accountId))
            throw new AccessForbiddenException("Hephaestus could not confirm that you can read this repository.");
    }

    private @Nullable AccountRefDTO requester(Review review) {
        var id = review.getRequestedById();
        return id == null
                ? null
                : references.accounts(review.getWorkspaceId(), List.of(id)).get(id);
    }
}
