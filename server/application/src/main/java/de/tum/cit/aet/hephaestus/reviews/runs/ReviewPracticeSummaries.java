package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private final ReviewPracticeRepository assignments;
    private final LearningEntries learning;
    private final ReviewItemRepository members;

    /** Reads each kind of fact in one query for all of the reviews, in the caller's transaction. */
    Reads read(long workspaceId, List<UUID> reviewIds) {
        return new Reads(workspaceId, reviewIds);
    }

    /** What one page of reviews reads about its practices. */
    final class Reads {
        private final Map<UUID, List<ReviewPractice>> assignmentsByReview;
        private final Map<Long, LearningEntries.Entry> entries;
        private final Map<Long, LearningEntries.Version> versionById;
        private final Map<UUID, Map<Long, ReviewItemRepository.PracticeCounts>> counts = new HashMap<>();
        /** The reason of each done practice whose run produced only refused candidates. */
        private final Map<UUID, Map<Long, String>> candidateRefusals;

        private Reads(long ws, List<UUID> ids) {
            assignmentsByReview =
                    assignments.findByWorkspaceIdAndReviewIdInOrderByReviewIdAscPracticeIdAsc(ws, ids).stream()
                            .collect(Collectors.groupingBy(ReviewPractice::getReviewId));
            var practiceIds = assignmentsByReview.values().stream()
                    .flatMap(List::stream)
                    .map(ReviewPractice::getPracticeId)
                    .collect(Collectors.toSet());
            entries = learning.withIds(ws, practiceIds).stream()
                    .collect(Collectors.toMap(LearningEntries.Entry::id, Function.identity()));
            var versionIds = assignmentsByReview.values().stream()
                    .flatMap(List::stream)
                    .map(ReviewPractice::getPracticeVersionId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            versionById = learning.versions(ws, versionIds);
            candidateRefusals = members.candidateRefusals(ws, ids, null);
            members.practiceCounts(ws, ids)
                    .forEach(row -> counts.computeIfAbsent(row.getReviewId(), ignored -> new HashMap<>())
                            .put(row.getPracticeId(), row));
        }

        /** Every practice of the review. */
        List<ReviewPractice> assigned(Review review) {
            return assignmentsByReview.getOrDefault(review.getId(), List.of());
        }

        List<ReviewPracticeDTO> summaries(Review review) {
            var stored = counts.getOrDefault(review.getId(), Map.of());
            var refusals = candidateRefusals.getOrDefault(review.getId(), Map.of());
            return assigned(review).stream()
                    .map(a -> {
                        var entry = entries.get(a.getPracticeId());
                        if (entry == null || entry.type() != LearningType.PRACTICE)
                            throw new EntityNotFoundException("Practice", a.getPracticeId());
                        var v = a.getPracticeVersionId() == null ? null : versionById.get(a.getPracticeVersionId());
                        if (v != null && (v.type() != LearningType.PRACTICE || v.entryId() != entry.id()))
                            throw new EntityNotFoundException("Practice", a.getPracticeId());
                        var count = stored.get(a.getPracticeId());
                        var stage = stage(a, count);
                        var reason = a.shownReason(refusals.get(a.getPracticeId()));
                        return new ReviewPracticeDTO(
                                entry.key(),
                                v == null ? "Unknown practice version" : v.name(),
                                a.getPracticeVersionId() == null
                                        ? null
                                        : a.getPracticeVersionId().toString(),
                                v == null ? null : v.number(),
                                stage,
                                reason);
                    })
                    .toList();
        }
    }

    static ReviewPracticeStage stage(ReviewPractice practice, ReviewItemRepository.@Nullable PracticeCounts stored) {
        if (stored == null || !stored.getEnded()) return ReviewPracticeStage.of(practice.getStatus(), false, false);
        return ReviewPracticeStage.of(practice.getStatus(), true, stored.getReviewed() > 0);
    }
}
