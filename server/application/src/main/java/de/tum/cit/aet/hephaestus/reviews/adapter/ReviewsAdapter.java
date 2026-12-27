package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewsAdapter implements Reviews {
    private final UsageReleaseRepository counts;
    private final ResearchRowsRepository rows;

    @Override
    public List<Usage> usage(LocalDate from, LocalDate through) {
        return counts.count(from.atStartOfDay(), through.atStartOfDay()).stream()
                .map(count -> new Usage(
                        count.period(),
                        Figure.valueOf(count.figure()),
                        count.workspaces(),
                        count.total(),
                        count.largest()))
                .toList();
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
                                ReviewWithholdings.shownToStaff(row.getReason())))
                        .toList());
    }
}
