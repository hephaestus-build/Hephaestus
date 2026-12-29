package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewItemCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewResultCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** The practices of a page of reviews: where each one stands, and what it planned. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewPracticeSummaries {
    private final ReviewLiveQueryService live;
    private final ReviewPracticeRepository assignments;
    private final Practices labels;
    private final ReviewPracticeQueries practices;
    private final ReviewItemRepository members;

    /** Reads each kind of fact in one query for all of the reviews, in the caller's transaction. */
    Reads read(long workspaceId, List<UUID> reviewIds, boolean onMemberRoutes, Set<Long> reportVersionIds) {
        return new Reads(workspaceId, reviewIds, onMemberRoutes, reportVersionIds);
    }

    /** What one page of reviews reads about its practices. */
    final class Reads {
        private final Set<Long> visible;
        private final Map<UUID, List<ReviewPractice>> assignmentsByReview;
        private final Map<Long, PresentPractice> slugs;
        private final Map<Long, PracticeVersionFacts> versionById;
        private final Map<UUID, Map<Long, ReviewItemRepository.PracticeCounts>> counts = new HashMap<>();
        /** The reason of each done practice whose run produced only refused candidates. */
        private final Map<UUID, Map<Long, String>> candidateRefusals;

        private Reads(long ws, List<UUID> ids, boolean onMemberRoutes, Set<Long> reportVersionIds) {
            assignmentsByReview =
                    assignments.findByWorkspaceIdAndReviewIdInOrderByReviewIdAscPracticeIdAsc(ws, ids).stream()
                            .collect(Collectors.groupingBy(ReviewPractice::getReviewId));
            var practiceIds = assignmentsByReview.values().stream()
                    .flatMap(List::stream)
                    .map(ReviewPractice::getPracticeId)
                    .collect(Collectors.toSet());
            visible = onMemberRoutes ? live.enabled(ws, List.copyOf(practiceIds)) : practiceIds;
            slugs = labels.practices(ws, visible);
            var versionIds = assignmentsByReview.values().stream()
                    .flatMap(List::stream)
                    .map(ReviewPractice::getPracticeVersionId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toCollection(HashSet::new));
            versionIds.addAll(reportVersionIds);
            versionById = practices.versions(ws, versionIds);
            candidateRefusals = members.candidateRefusals(ws, ids, null);
            members.practiceCounts(ws, ids)
                    .forEach(row -> counts.computeIfAbsent(row.getReviewId(), ignored -> new HashMap<>())
                            .put(row.getPracticeId(), row));
        }

        Map<String, String> reviewDigests() {
            return versionById.values().stream()
                    .collect(Collectors.toMap(
                            version -> Long.toString(version.id()), PracticeVersionFacts::reviewDigest));
        }

        /** Every practice of the review. */
        List<ReviewPractice> assigned(Review review) {
            return assignmentsByReview.getOrDefault(review.getId(), List.of());
        }

        /** The practices that the reader sees: on the member routes only those that give feedback now. */
        List<ReviewPractice> visible(Review review) {
            return assigned(review).stream()
                    .filter(row -> visible.contains(row.getPracticeId()))
                    .toList();
        }

        List<ReviewPracticeDTO> summaries(Review review, Function<Long, @Nullable ReviewResultCountsDTO> results) {
            var stored = counts.getOrDefault(review.getId(), Map.of());
            var refusals = candidateRefusals.getOrDefault(review.getId(), Map.of());
            return visible(review).stream()
                    .map(a -> {
                        var slug = Objects.requireNonNull(slugs.get(a.getPracticeId()))
                                .slug();
                        var v = PracticeVersionFacts.pinned(versionById, a.getPracticeId(), a.getPracticeVersionId());
                        var count = stored.get(a.getPracticeId());
                        var stage = stage(review, a, count);
                        return new ReviewPracticeDTO(
                                slug,
                                practiceName(v),
                                a.getPracticeVersionId() == null
                                        ? null
                                        : a.getPracticeVersionId().toString(),
                                v == null ? null : v.number(),
                                stage,
                                ReviewWithholdings.shownToStaff(
                                        review.getAudience(), a.shownReason(refusals.get(a.getPracticeId()))),
                                itemCounts(review, stage, count),
                                results.apply(a.getPracticeId()),
                                a.getLevel());
                    })
                    .toList();
        }
    }

    /**
     * Where one practice of the review stands. A scan has no progress, because it lists its items in pages, so its
     * practices keep their stored status.
     */
    static ReviewPracticeStage stage(
            Review review, ReviewPractice practice, ReviewItemRepository.@Nullable PracticeCounts stored) {
        if (stored == null || !review.getKind().checksOneItem() || !stored.getEnded())
            return ReviewPracticeStage.of(practice.getStatus(), false, false);
        return ReviewPracticeStage.of(practice.getStatus(), true, stored.getPending() == 0 && stored.getReviewed() > 0);
    }

    /**
     * One practice's planned pairs by what became of them: a pending pair is not reviewed once the review closed. While
     * the practice's result is pending, a withheld pair would tell a practice without a result from one with a result.
     */
    static ReviewItemCountsDTO itemCounts(
            Review review, ReviewPracticeStage stage, ReviewItemRepository.@Nullable PracticeCounts stored) {
        if (stored == null) return new ReviewItemCountsDTO(0, 0, 0, 0, 0);
        return stage == ReviewPracticeStage.RESULT_PENDING
                ? new ReviewItemCountsDTO(Math.toIntExact(stored.getListed()), 0, 0, 0, 0)
                : new ReviewItemCountsDTO(
                        Math.toIntExact(stored.getListed()),
                        Math.toIntExact(stored.getReviewed()),
                        Math.toIntExact(stored.getReused()),
                        Math.toIntExact(stored.getWithheld()),
                        review.getStatus().isTerminal() ? Math.toIntExact(stored.getPending()) : 0);
    }

    /** The name of the practice version that a review pinned. */
    static String practiceName(@Nullable PracticeVersionFacts version) {
        return version == null || version.name() == null ? "Unknown practice version" : version.name();
    }
}
