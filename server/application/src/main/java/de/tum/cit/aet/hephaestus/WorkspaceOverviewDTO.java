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
        @Nullable ReviewState reviews,
        @Nullable FeedbackState feedback,
        @Nullable ModelState models,
        @Nullable IntegrationState integrations,
        @Nullable Boolean silentMode,
        @Nullable Boolean practicesChosen,
        @Nullable Boolean firstReviewAvailable,
        @Nullable Long pendingPracticeUpdates) {

    public record ReviewState(
            boolean automatic,
            boolean onRequest,
            boolean sourceReady,
            @NonNull List<ReviewHealthDTO.Code> faults) {}

    public record FeedbackState(
            boolean paused,
            boolean automatic,
            boolean onRequest,
            boolean workCopyEnabled,
            @Nullable Pause pause) {}

    public record Pause(@NonNull Instant at, @Nullable String by) {}

    public record ModelState(
            boolean reviewReady,
            boolean chatReady,
            boolean reviewNeedsBudget,
            boolean budgetReached,
            boolean unpricedUsage,
            boolean reviewUnavailable,
            boolean chatUnavailable) {}

    public record IntegrationState(
            @NonNull List<IntegrationKind> connected, @NonNull List<WorkspaceNoticeDTO> faults) {}
}
