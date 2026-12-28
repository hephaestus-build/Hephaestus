package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.notices.WorkspaceNoticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO;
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
        @Nullable Boolean commentDeliveryFailed,
        @Nullable Boolean practicesChosen,
        @Nullable Boolean firstReviewAvailable,
        @Nullable Long pendingPracticeUpdates) {

    public record OverviewReviewState(
            boolean automatic,
            boolean onRequest,
            boolean sourceReady,
            @NonNull List<ReviewHealthDTO.Code> faults) {}

    public record OverviewFeedbackState(
            boolean paused,
            boolean automatic,
            boolean onRequest,
            boolean workCopyEnabled,
            @Nullable OverviewFeedbackPause pause) {}

    public record OverviewFeedbackPause(
            @NonNull Instant at, @Nullable String by) {}

    public record OverviewModelState(
            boolean reviewReady,
            boolean chatReady,
            boolean reviewNeedsBudget,
            boolean budgetReached,
            boolean unpricedUsage,
            boolean reviewUnavailable,
            boolean chatUnavailable) {}

    public record OverviewIntegrationState(
            @NonNull List<IntegrationKind> connected,
            @NonNull List<WorkspaceNoticeDTO> faults) {}
}
