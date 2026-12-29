package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository.CoveragePair;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoverageFileDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoveragePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewExcludedFileDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFileCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPairDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPairStatus;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
 * as for ten thousand: one for the pairs, one for their paths, and the exclusions come with the review row. The check
 * of which results staff may read adds statements only when a pair has one.
 *
 * <p>A board review reads as unknown, as on every shared page (ADR 0167 decision 3). A pair names only a result that
 * Practice reviews shows to staff.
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
    private final Practices labels;
    private final ReviewPracticeQueries practices;
    private final ReviewItemRepository members;
    private final ItemIndexService items;
    private final ScanReportService scanReports;
    private final ResultFactsQuery results;

    public ReviewFileCoverageDTO coverage(long workspaceId, UUID reviewId, long readerAccountId) {
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(found -> readable(found, readerAccountId))
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
        var rows = assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, reviewId).stream()
                .toList();
        var counts = members.practiceCounts(workspaceId, List.of(reviewId)).stream()
                .collect(Collectors.toMap(ReviewItemRepository.PracticeCounts::getPracticeId, Function.identity()));
        var pairs = members.coveragePairs(workspaceId, reviewId).stream().toList();
        var paths = items.paths(
                workspaceId,
                pairs.stream()
                        .filter(pair -> !pair.getOnReviewedItem())
                        .map(CoveragePair::getItemId)
                        .distinct()
                        .toList());
        var resultIds = pairs.stream()
                .map(CoveragePair::getResultId)
                .filter(Objects::nonNull)
                .toList();
        var readable = results.readableByStaff(workspaceId, resultIds);
        var slugs = labels
                .practices(
                        workspaceId,
                        Stream.concat(
                                        rows.stream().map(ReviewPractice::getPracticeId),
                                        pairs.stream().map(CoveragePair::getPracticeId))
                                .collect(Collectors.toSet()))
                .values()
                .stream()
                .collect(Collectors.toMap(PresentPractice::id, PresentPractice::slug));
        Map<Long, ReviewPairDTO> itemPairs = new HashMap<>();
        // Path order, the same on every read, so the cap always keeps the same files.
        Map<String, List<ReviewPairDTO>> files = new TreeMap<>();
        var pending = rows.stream()
                .filter(row -> ReviewPracticeSummaries.stage(review, row, counts.get(row.getPracticeId()))
                        == ReviewPracticeStage.RESULT_PENDING)
                .map(ReviewPractice::getPracticeId)
                .collect(Collectors.toSet());
        for (var row : pairs) {
            var slug = Objects.requireNonNull(slugs.get(row.getPracticeId()));
            // As its counts, a pair says nothing before the review accepts the practice's result.
            var pair = pending.contains(row.getPracticeId())
                    ? new ReviewPairDTO(slug, ReviewPairStatus.LISTED, null, null)
                    : pair(review, row, slug, readable);
            if (row.getOnReviewedItem()) itemPairs.put(row.getPracticeId(), pair);
            else
                files.computeIfAbsent(Objects.requireNonNull(paths.get(row.getItemId())), path -> new ArrayList<>())
                        .add(pair);
        }
        var excluded = excluded(review);
        return new ReviewFileCoverageDTO(
                review.getId(),
                review.getStatus(),
                practices(review, rows, slugs, counts, itemPairs),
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
     * Whether the reader may read the review's coverage: a board review never, and a trial only for the admin who started
     * it.
     */
    private static boolean readable(Review review, long readerAccountId) {
        return !review.hiddenFromReviewHistory(readerAccountId) && BoardAudience.shown(review);
    }

    private static ReviewPairDTO pair(Review review, CoveragePair row, String slug, Set<UUID> readable) {
        var status = ReviewPairStatus.of(
                ReviewItemState.valueOf(row.getState()), review.getStatus().isTerminal());
        var stop = review.getStopReason();
        var stopReason = stop == null ? null : stop.name();
        var stored = ReviewWithholdings.shownToStaff(review.getAudience(), row.getReason());
        var reason = switch (status) {
            case JUDGED, REUSED -> null;
            case WITHHELD -> stored;
            case LISTED, NOT_REVIEWED -> stored != null ? stored : stopReason;
        };
        var result = row.getResultId();
        boolean shownResult = (status == ReviewPairStatus.JUDGED || status == ReviewPairStatus.REUSED)
                && result != null
                && readable.contains(result);
        return new ReviewPairDTO(slug, status, reason, shownResult ? result : null);
    }

    private List<ReviewCoveragePracticeDTO> practices(
            Review review,
            List<ReviewPractice> rows,
            Map<Long, String> slugs,
            Map<Long, ReviewItemRepository.ReviewPracticeCounts> counts,
            Map<Long, ReviewPairDTO> itemPairs) {
        var versionIds = rows.stream()
                .map(ReviewPractice::getPracticeVersionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var versionsById = practices.versions(review.getWorkspaceId(), versionIds);
        return rows.stream()
                .map(row -> {
                    var slug = Objects.requireNonNull(slugs.get(row.getPracticeId()));
                    var version =
                            PracticeVersionFacts.pinned(versionsById, row.getPracticeId(), row.getPracticeVersionId());
                    var level = row.getLevel();
                    return new ReviewCoveragePracticeDTO(
                            slug,
                            ReviewPracticeSummaries.practiceName(version),
                            level,
                            ReviewPracticeSummaries.itemCounts(
                                    review,
                                    ReviewPracticeSummaries.stage(review, row, counts.get(row.getPracticeId())),
                                    counts.get(row.getPracticeId())),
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
}
