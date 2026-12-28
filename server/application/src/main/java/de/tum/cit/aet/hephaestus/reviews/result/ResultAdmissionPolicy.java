package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultAdmissionPolicy {
    private final WorkspaceQueries workspaces;
    private final PracticeReviewCoverageService coverage;
    private final HistoryCustodyQuery custody;
    private final SharedWorkAiCheck sharedWorkAi;
    private final SavedTrialInputs inputs;

    /**
     * What staging and every seal may admit for the review's job now. A review that the board review switch keeps from every
     * model admits nothing; a rule that cannot be read throws, so the caller's transaction admits and withholds nothing.
     * Of the review settings, only the review scope decides here, for the work and for each person. Every other setting
     * is about sending, and the feedback gate asks it.
     */
    public Assessment assess(long workspaceId, Review review, UUID jobId) {
        boolean boardRefused = !sharedWorkAi.permits(workspaceId, review.getId());
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        var people = coverage.admission(workspace);
        String scopeReason = !workspace.active()
                ? ReviewWithholdings.WORKSPACE_INACTIVE
                : !coverage.admitsWork(workspaceId, people.scope(), review.getItemId())
                        ? ReviewWithholdings.OUTSIDE_REVIEW_SCOPE
                        : null;
        if (scopeReason == null && !inputs.available(review))
            scopeReason = ReviewStopReason.READINESS_REFUSED.name();
        var authority = custody.find(workspaceId, List.of(jobId));
        return new Assessment(
                boardRefused,
                authority,
                !authority.complete() || !authority.sourceJobIds().contains(jobId),
                scopeReason,
                people);
    }

    public record Assessment(
            boolean boardRefused,
            HistoryCustody copyAuthority,
            boolean authorityUnavailable,
            @Nullable String scopeReason,
            PracticeReviewCoverageService.Admission people) {
        /** Why the member must be withheld; the board review switch names a review that no model may read before all else. */
        public @Nullable String reason(@Nullable Long developerId) {
            if (boardRefused) return ReviewStopReason.BOARD_REVIEWS_OFF.name();
            if (authorityUnavailable) return ReviewWithholdings.COPY_AUTHORITY_UNAVAILABLE;
            if (scopeReason != null || developerId == null) return scopeReason;
            if (!people.eligible().contains(developerId)) return ReviewWithholdings.ROLE_UNAVAILABLE;
            return people.scope().admitsPerson(developerId) ? null : ReviewWithholdings.OUTSIDE_REVIEW_SCOPE;
        }
    }
}
