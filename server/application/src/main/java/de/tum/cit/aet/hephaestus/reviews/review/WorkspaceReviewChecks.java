package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.contract.WorkSourceReadiness;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "overview", propagate = false)
public class WorkspaceReviewChecks {
    private static final ReviewFilterParams FIRST_WORKSPACE_REVIEW = new ReviewFilterParams(
            List.of(ReviewStatus.COMPLETE, ReviewStatus.PARTIAL),
            ReviewKind.ITEM,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    private final WorkspaceQueries workspaces;
    private final WorkSourceReadiness sources;
    private final ReviewHealthService reviewHealth;
    private final ReviewSummaryQueryService reviewSummaries;

    public boolean hasFirst(long workspaceId, long reader) {
        return reviewSummaries.count(workspaceId, FIRST_WORKSPACE_REVIEW, reader) > 0;
    }

    public OverviewReviewState reviews(WorkspaceContext workspace, long reader) {
        var features = workspaces.findById(workspace.id()).orElseThrow().features();
        List<ReviewHealthDTO.Code> faults = reviewHealth.health(workspace, reader).stream()
                .map(ReviewHealthDTO.Problem::code)
                .filter(code -> switch (code) {
                    case REVIEWS_OFF, AUTOMATIC_REVIEWS_OFF, DELIVERY_PAUSED, FEEDBACK_OFF -> false;
                    case NO_MODEL ->
                        features.practicesEnabled()
                                && (features.eventReviewsEnabled() || features.requestReviewsEnabled());
                    default -> true;
                })
                .distinct()
                .toList();
        return new OverviewReviewState(
                features.practicesEnabled() && features.eventReviewsEnabled(),
                features.practicesEnabled() && features.requestReviewsEnabled(),
                sources.hasReadySource(workspace.id()),
                faults);
    }

    @NamedInterface(name = "overview", propagate = false)
    public record OverviewReviewState(
            boolean automatic,
            boolean onRequest,
            boolean sourceReady,
            @NonNull List<ReviewHealthDTO.Code> faults) {}
}
