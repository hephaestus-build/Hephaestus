package de.tum.cit.aet.hephaestus.reviews.scan;

import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanAvailabilityDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanReportDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanRepositoryVisibility;
import de.tum.cit.aet.hephaestus.work.framework.ScanScopes;
import de.tum.cit.aet.hephaestus.work.spi.StoredRepositoryVisibility;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryVisibilityConfirmations;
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
    private final StoredRepositoryVisibility storedVisibility;
    private final RepositoryVisibilityConfirmations confirmations;
    private final ScanScopes scanScopes;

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
                                : 0,
                        repositoryVisibility(review)));
    }

    /** Where the provider shows the repository, or null when its source is gone. */
    public @Nullable String repositoryUrl(Review review) {
        return Objects.requireNonNull(references
                        .items(review.getWorkspaceId(), List.of(review.getItemId()))
                        .get(review.getItemId()))
                .url();
    }

    private @Nullable AccountRefDTO requester(Review review) {
        var id = review.getRequestedById();
        return id == null
                ? null
                : references.accounts(review.getWorkspaceId(), List.of(id)).get(id);
    }

    /**
     * Whether the scan's repository is public, as Hephaestus last recorded it and a sync or a GitLab system hook confirmed it recently: only such
     * a scan exports (ADR 0125 decision 7). An item that names no repository is not public.
     */
    public ScanRepositoryVisibility repositoryVisibility(Review review) {
        var item = references
                .referenced(review.getWorkspaceId(), List.of(review.getItemId()))
                .get(review.getItemId());
        Long repository = item == null || !scanScopes.contains(item.ref().kind())
                ? null
                : item.ref().sourceId();
        var stored =
                repository == null ? null : storedVisibility.stored(repository).orElse(null);
        if (stored == null || !stored.publicOnProvider()) return ScanRepositoryVisibility.NOT_PUBLIC;
        return confirmations.confirmedPublic(review.getWorkspaceId(), stored.nativeId())
                ? ScanRepositoryVisibility.PUBLIC
                : ScanRepositoryVisibility.UNCONFIRMED;
    }
}
