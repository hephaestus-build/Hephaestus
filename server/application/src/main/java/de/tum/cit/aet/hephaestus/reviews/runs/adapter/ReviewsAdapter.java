package de.tum.cit.aet.hephaestus.reviews.runs.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.runs.contract.Reviews;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewsAdapter implements Reviews {
    private final UsageRepository usage;
    private final ResearchRowsRepository rows;

    @Override
    public Usage usage() {
        return usage.count();
    }

    @Override
    public ForResearch forResearch(long workspaceId, Set<UUID> reviewIds) {
        UUID[] ids = reviewIds.toArray(UUID[]::new);
        return new ForResearch(
                rows.reviews(workspaceId, ids).stream()
                        .map(row -> new ReviewRow(
                                row.getId(),
                                row.getKind(),
                                row.getOrigin(),
                                row.getStatus(),
                                row.getOrderedAt(),
                                row.getCompletedAt()))
                        .toList(),
                rows.reviewPractices(workspaceId, ids).stream()
                        .map(row -> new ReviewPracticeRow(
                                row.getReviewId(),
                                row.getPracticeId(),
                                row.getPracticeVersionId(),
                                row.getStatus(),
                                // The person whose setting held the practice back can be one who gave no research
                                // consent.
                                ReviewWithholdings.outsideAdministration(row.getReason())))
                        .toList());
    }
}
