package de.tum.cit.aet.hephaestus.reviews.practices.scan;

import de.tum.cit.aet.hephaestus.accounts.core.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.framework.ScanScopes;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamReaders;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.practices.review.report.FrozenScanReport;
import de.tum.cit.aet.hephaestus.reviews.practices.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanAvailabilityDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanPracticeRefDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanProgressDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanReportDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanRepositoryVisibility;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.StoredRepositoryVisibility;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryVisibilityConfirmations;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ScanQueryService {
    private final ReviewRepository reviews;
    private final ReviewService service;
    private final ReviewRuntimeQuery runtime;
    private final ScanReportService reports;
    private final ProductReferenceQuery references;
    private final ReviewContentStates contentStates;
    private final StoredRepositoryVisibility storedVisibility;
    private final RepositoryVisibilityConfirmations confirmations;
    private final TeamReaders readers;
    private final ScanScopes scanScopes;

    public Page<ScanSummaryDTO> list(
            long workspaceId, @Nullable Long repositoryItemId, @Nullable ReviewStatus status, Pageable pageable) {
        var page = reviews.findScans(
                ReviewKind.SCAN.name(),
                workspaceId,
                repositoryItemId,
                status == null ? null : status.name(),
                TeamReaders.parameter(readers.readableTeams(workspaceId)),
                pageable);
        if (page.isEmpty()) return page.map(this::summary);
        var refs = references.items(
                workspaceId, page.stream().map(Review::getItemId).distinct().toList());
        var accounts = references.accounts(
                workspaceId,
                page.stream()
                        .map(Review::getRequestedById)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList());
        var recorded = page.stream().collect(Collectors.toMap(Function.identity(), reports::recorded));
        var counts = reports.currentCounts(workspaceId, recorded);
        // A scan pins a commit, never a submitted version, so it is never unavailable: the state is SHOWN or HIDDEN.
        var states = contentStates.forReader(workspaceId, page.getContent());
        return page.map(r -> summary(
                r,
                states.get(r.getId()) == ReviewContentState.SHOWN,
                Objects.requireNonNull(refs.get(r.getItemId())),
                r.getRequestedById() == null ? null : accounts.get(r.getRequestedById()),
                Objects.requireNonNull(recorded.get(r)),
                Objects.requireNonNull(counts.get(r.getId()))));
    }

    public ScanSummaryDTO summary(Review review) {
        return summary(review, contentStates.shows(review.getWorkspaceId(), review), reports.currentCounts(review));
    }

    private ScanSummaryDTO summary(Review review, boolean shown, ScanCountsDTO counts) {
        var frozen = reports.recorded(review);
        var refs = references.items(review.getWorkspaceId(), List.of(review.getItemId()));
        var account = review.getRequestedById() == null
                ? null
                : references
                        .accounts(review.getWorkspaceId(), List.of(review.getRequestedById()))
                        .get(review.getRequestedById());
        return summary(review, shown, Objects.requireNonNull(refs.get(review.getItemId())), account, frozen, counts);
    }

    /**
     * A reader whom the guard does not let read the team reads a team scan's metadata only (ADR 0167 decision 3), and
     * not who asked for it. Its times are UTC days (ADR 0125 decision 14).
     */
    private ScanSummaryDTO summary(
            Review review,
            boolean shown,
            ItemRefDTO repository,
            @Nullable AccountRefDTO account,
            FrozenScanReport frozen,
            ScanCountsDTO counts) {
        var startedAt = review.getChecks().path("startedAt").isString()
                ? Instant.parse(review.getChecks().path("startedAt").asString())
                : null;
        return new ScanSummaryDTO(
                review.getId(),
                shown ? ReviewContentState.SHOWN : ReviewContentState.HIDDEN,
                shown ? repository : ReviewContentStates.withheld(repository, true),
                shown ? review.getChecks().path("ref").asString() : null,
                shown ? Objects.requireNonNull(review.getItemVersion()) : null,
                review.getOrigin(),
                review.getStatus(),
                shown ? account : null,
                shown ? review.getCreatedAt() : ReviewContentStates.day(review.getCreatedAt()),
                shown ? startedAt : ReviewContentStates.dayOrNull(startedAt),
                shown ? review.getCompletedAt() : ReviewContentStates.dayOrNull(review.getCompletedAt()),
                frozen.practices().size(),
                shown ? counts : null,
                shown ? frozen.baselineScanId() : null,
                review.getStopReason());
    }

    public ScanDetailDTO detail(long workspaceId, UUID id) {
        var review = reports.require(workspaceId, id);
        var counts = reports.currentCounts(review);
        var summary = summary(review, contentStates.shows(workspaceId, review), counts);
        var report = reports.recorded(review);
        var usage = runtime.usage(workspaceId, id);
        var jobs = runtime.jobCounts(workspaceId, List.of(id)).getOrDefault(id, Map.of());
        return new ScanDetailDTO(
                summary,
                summary.contentState() != ReviewContentState.SHOWN
                        ? List.of()
                        : report.practices().stream()
                                .map(p -> new ScanPracticeRefDTO(
                                        p.practiceId(),
                                        p.practiceVersionId(),
                                        p.number(),
                                        p.practiceSlug(),
                                        p.practiceName(),
                                        p.reviewDigest()))
                                .toList(),
                Objects.requireNonNull(review.getBudgetUsd()).toPlainString(),
                usage.costUsd() == null ? null : usage.costUsd().toPlainString(),
                // Progress is coverage, which a team scan's metadata keeps.
                new ScanProgressDTO(
                        counts.practiceItemPairs(),
                        counts.reviewed() + counts.withheld(),
                        Math.toIntExact(jobs.getOrDefault(ReviewJobStatus.RUNNING, 0L)),
                        Math.toIntExact(jobs.getOrDefault(ReviewJobStatus.QUEUED, 0L))));
    }

    @Transactional
    public ScanDetailDTO cancel(long workspaceId, UUID id) {
        reports.requireShown(workspaceId, id);
        service.cancel(workspaceId, id);
        return detail(workspaceId, id);
    }

    public ScanReportDTO report(long workspaceId, UUID id) {
        var review = reports.requireShown(workspaceId, id);
        var recorded = reports.recorded(review);
        var expired = reports.expired(review);
        int withheld = expired ? 0 : reports.withheldProofPairs(review, null);
        return new ScanReportDTO(
                // One admission decision per request: requireShown admitted this read, and a second membership read
                // that disagreed would mark the summary hidden beside the report's content.
                summary(review, true, reports.currentCounts(review)),
                review.getStatus() == ReviewStatus.COMPLETE,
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
