package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.PracticeDrafts;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewItemRepository.CoveragePair;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewCoverageFileDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewCoveragePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewExcludedFileDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewFileCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewPairDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewPairStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.practices.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which files a review covered, practice by practice (REVIEWS-CONTRACT § Coverage by file). A projection of the planned
 * pairs and of the inventory's exclusions; it stores nothing. The read costs the same number of statements for one file
 * as for ten thousand: one for the pairs, one for their paths, and the exclusions come with the review row.
 *
 * <p>A team review reads only for a reader whom the content audience guard admits (ADR 0167 decision 3). Every other
 * reader gets the answer of an unknown review, and a pair's observation stays null unless the guard admits it too.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewFileCoverageService {
    /** The most files, and separately the most excluded files, that one read lists, in path order. */
    static final int CAP = 10_000;

    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final PracticeRepository practices;
    private final PracticeDrafts drafts;
    private final PracticeVersionRepository versions;
    private final ReviewItemRepository members;
    private final ReviewContentStates contentStates;
    private final ContentAudienceGuard audience;
    private final ItemIndexService items;
    private final ScanReportService scanReports;
    private final TeamReviewQueryService teamReviews;

    public ReviewFileCoverageDTO coverage(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(found -> readable(found, readerAccountId))
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
        var rows = assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, reviewId);
        var counts = members.practiceCounts(workspaceId, List.of(reviewId)).stream()
                .collect(Collectors.toMap(ReviewItemRepository.PracticeCounts::getPracticeId, Function.identity()));
        var pairs = members.coveragePairs(workspaceId, reviewId);
        var paths = items.paths(
                workspaceId,
                pairs.stream()
                        .filter(pair -> !pair.getOnReviewedItem())
                        .map(CoveragePair::getItemId)
                        .distinct()
                        .toList());
        // Read after the rows: a version that ended in between, and whose rows went, must not read as zero coverage.
        if (!contentStates.unavailable(workspaceId, List.of(review)).isEmpty()) return unavailable(review);
        var readable = review.getAudience() == ReviewAudience.TEAM
                ? readableObservations(
                        workspaceId,
                        pairs.stream()
                                .map(CoveragePair::getResultId)
                                .filter(Objects::nonNull)
                                .toList(),
                        readerAccountId)
                : null;
        var practicesById = practices(
                workspaceId,
                Stream.concat(
                                rows.stream().map(ReviewPractice::getPracticeId),
                                pairs.stream().map(CoveragePair::getPracticeId))
                        .distinct()
                        .toList());
        Map<Long, ReviewPairDTO> itemPairs = new HashMap<>();
        // Path order, the same on every read, so the cap always keeps the same files.
        Map<String, List<ReviewPairDTO>> files = new TreeMap<>();
        for (var row : pairs) {
            var slug = Objects.requireNonNull(practicesById.get(row.getPracticeId()))
                    .getSlug();
            var pair = pair(review, row, slug, readable);
            if (row.getOnReviewedItem()) itemPairs.put(row.getPracticeId(), pair);
            else
                files.computeIfAbsent(Objects.requireNonNull(paths.get(row.getItemId())), path -> new ArrayList<>())
                        .add(pair);
        }
        var excluded = excluded(review);
        return new ReviewFileCoverageDTO(
                review.getId(),
                review.getStatus(),
                ReviewContentState.SHOWN,
                practices(review, rows, practicesById, counts, itemPairs),
                files.entrySet().stream()
                        .limit(CAP)
                        .map(file -> new ReviewCoverageFileDTO(
                                file.getKey(),
                                file.getValue().stream()
                                        .sorted(Comparator.comparing(ReviewPairDTO::practiceSlug))
                                        .toList()))
                        .toList(),
                files.size(),
                files.size() > CAP,
                excluded == null ? null : excluded.stream().limit(CAP).toList(),
                excluded == null ? null : excluded.size(),
                excluded == null ? null : excluded.size() > CAP);
    }

    /**
     * The observations among {@code resultIds} that the guard lets the reader read. The guard binds one parameter for
     * each id, so a scan with more judged pairs than a statement can bind asks it in parts of {@link #CAP}.
     */
    private Set<UUID> readableObservations(long workspaceId, List<UUID> resultIds, long readerAccountId) {
        Set<UUID> readable = new HashSet<>();
        for (int from = 0; from < resultIds.size(); from += CAP)
            readable.addAll(audience.readableObservations(
                    workspaceId, resultIds.subList(from, Math.min(from + CAP, resultIds.size())), readerAccountId));
        return readable;
    }

    /**
     * The coverage of a review of the team project {@code teamId}, on the team's member routes. A review that the reader
     * may not read, a review of another team project and an unknown review read alike, as an unknown review.
     */
    public ReviewFileCoverageDTO teamCoverage(long workspaceId, UUID teamId, UUID reviewId, long readerAccountId) {
        var review = teamReviews.readable(workspaceId, reviewId, readerAccountId);
        if (!teamId.equals(review.getAudienceTeamId()))
            throw new EntityNotFoundException("Review", reviewId.toString());
        return coverage(workspaceId, reviewId, readerAccountId);
    }

    /**
     * Whether the reader may read the review's coverage: a team review only through the guard, and a trial only for
     * the admin who started it.
     */
    private boolean readable(Review review, long readerAccountId) {
        if (review.isTrialOfAnother(readerAccountId)) return false;
        return review.getAudience() != ReviewAudience.TEAM
                || audience.mayReadReview(review.getWorkspaceId(), review.getId(), readerAccountId);
    }

    private static ReviewPairDTO pair(Review review, CoveragePair row, String slug, @Nullable Set<UUID> readable) {
        var status = ReviewPairStatus.of(
                ReviewItemState.valueOf(row.getState()), review.getStatus().isTerminal());
        var stop = review.getStopReason();
        var stopReason = stop == null ? null : stop.name();
        var stored = ReviewWithholdings.shownToStaff(row.getReason());
        var reason = switch (status) {
            case JUDGED, REUSED -> null;
            case WITHHELD -> stored;
            case LISTED, NOT_REVIEWED -> stored != null ? stored : stopReason;
        };
        var result = row.getResultId();
        boolean shownResult = (status == ReviewPairStatus.JUDGED || status == ReviewPairStatus.REUSED)
                && result != null
                && (readable == null || readable.contains(result));
        return new ReviewPairDTO(slug, status, reason, shownResult ? result : null);
    }

    /** The review's practices by id. A trial's draft practice is hidden from every query; its review keeps it here. */
    private Map<Long, Practice> practices(long workspaceId, List<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        return drafts.withDrafts(() -> practices.findByWorkspaceIdAndIdIn(workspaceId, practiceIds)).stream()
                .collect(Collectors.toMap(Practice::getId, Function.identity()));
    }

    private List<ReviewCoveragePracticeDTO> practices(
            Review review,
            List<ReviewPractice> rows,
            Map<Long, Practice> practicesById,
            Map<Long, ReviewItemRepository.ReviewPracticeCounts> counts,
            Map<Long, ReviewPairDTO> itemPairs) {
        var versionIds = rows.stream()
                .map(ReviewPractice::getPracticeVersionId)
                .filter(Objects::nonNull)
                .toList();
        Map<Long, PracticeVersion> versionsById = versionIds.isEmpty()
                ? Map.of()
                : versions.findByWorkspaceIdAndIdIn(review.getWorkspaceId(), versionIds).stream()
                        .collect(Collectors.toMap(PracticeVersion::getId, Function.identity()));
        return rows.stream()
                .map(row -> {
                    var practice = Objects.requireNonNull(practicesById.get(row.getPracticeId()));
                    var versionId = row.getPracticeVersionId();
                    var version = versionId == null ? null : versionsById.get(versionId);
                    var level = row.getLevel();
                    return new ReviewCoveragePracticeDTO(
                            practice.getSlug(),
                            ReviewSummaryQueryService.practiceName(version),
                            level,
                            ReviewSummaryQueryService.itemCounts(review, counts.get(row.getPracticeId())),
                            level == PracticeLevel.ITEM ? itemPairs.get(row.getPracticeId()) : null);
                })
                .sorted(Comparator.comparing(ReviewCoveragePracticeDTO::practiceSlug))
                .toList();
    }

    /**
     * The files that the inventory left out before planning, in path order, as the scan report reads them. Null for a
     * review without an inventory, and once the scan's raw proof expired: an empty list would claim that no file was
     * left out (REVIEWS-CONTRACT § Coverage by file, Expiry).
     */
    private @Nullable List<ReviewExcludedFileDTO> excluded(Review review) {
        var recorded = scanReports.exclusions(review);
        if (recorded == null) return null;
        return recorded.stream()
                .map(file -> new ReviewExcludedFileDTO(file.path(), file.reason()))
                .sorted(Comparator.comparing(ReviewExcludedFileDTO::path))
                .toList();
    }

    /** A review whose submitted version ended: no rows and no counts, never zero coverage (W5). */
    private static ReviewFileCoverageDTO unavailable(Review review) {
        return new ReviewFileCoverageDTO(
                review.getId(),
                review.getStatus(),
                ReviewContentState.UNAVAILABLE,
                List.of(),
                List.of(),
                null,
                false,
                List.of(),
                null,
                false);
    }
}
