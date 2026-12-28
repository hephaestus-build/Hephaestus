package de.tum.cit.aet.hephaestus.operations.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.aimodels.usage.OverviewModels.OverviewModelState;
import de.tum.cit.aet.hephaestus.delivery.notices.WorkspaceNoticeDTO;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeChecks.OverviewPracticeUpdates;
import de.tum.cit.aet.hephaestus.reviews.review.WorkspaceReviewChecks.OverviewReviewState;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record WorkspaceOverviewDTO(
        @NonNull Instant checkedAt,
        @Nullable OverviewReviewState reviews,
        @Nullable OverviewFeedbackState feedback,
        @Nullable OverviewModelState models,
        @Nullable OverviewIntegrationState integrations,
        @Nullable Boolean silentMode,
        @Nullable OverviewCommentDelivery commentDelivery,
        @Nullable Boolean practicesChosen,
        @Nullable Boolean firstReviewAvailable,
        @Nullable Boolean hasRuns,
        @Nullable OverviewPracticeUpdates practiceUpdates) {

    public record OverviewCommentDelivery(boolean failed, boolean unconfirmed) {}

    public record OverviewFeedbackState(
            boolean paused,
            boolean automatic,
            boolean onRequest,
            boolean workCopyEnabled,
            @Nullable OverviewFeedbackPause pause) {}

    public record OverviewFeedbackPause(
            @NonNull Instant at, @Nullable String by) {}

    public record OverviewIntegrationState(
            @NonNull List<IntegrationKind> connected,
            @NonNull List<WorkspaceNoticeDTO> faults) {}
}
