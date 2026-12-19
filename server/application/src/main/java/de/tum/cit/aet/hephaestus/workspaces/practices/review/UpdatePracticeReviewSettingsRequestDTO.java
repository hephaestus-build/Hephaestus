package de.tum.cit.aet.hephaestus.workspaces.practices.review;

import de.tum.cit.aet.hephaestus.workspaces.practices.review.dto.WorkspaceReviewScopeDTO;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeReviewField;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * PATCH body for per-workspace practice-review policy; {@code null} fields are unchanged. Reset is
 * applied before the value patch, so a field can be reset and re-set in one request.
 */
@Schema(description = "Update per-workspace practice-review policy. Null fields unchanged; 'reset' clears to inherit.")
public record UpdatePracticeReviewSettingsRequestDTO(
        @Schema(description = "Deliver feedback to already-merged PRs/MRs") @Nullable
        Boolean deliverToMerged,

        @Min(value = 0, message = "Cooldown must not be negative")
        @Max(value = 1440, message = "Cooldown must not exceed 1440 minutes")
        @Schema(description = "Minimum minutes between reviews for the same PR; 0 disables the cooldown")
        @Nullable
        Integer cooldownMinutes,

        @Schema(description = "Replaces repository and person coverage wholesale. Null leaves it unchanged.")
        @Valid
        @Nullable
        WorkspaceReviewScopeDTO reviewScope,

        @Schema(description = "Pause or activate external feedback. Resume never releases work from an older revision.")
        @Nullable
        PracticeDeliveryStatus deliveryStatus,

        @Schema(
                description =
                        "The default feedback mode. Null leaves it unchanged; DEFAULT_FEEDBACK_MODE in reset restores"
                                + " inheritance.")
        @Nullable
        FeedbackMode defaultFeedbackMode,

        @Schema(description = "Fields to reset back to inherit") @Nullable
        Set<PracticeReviewField> reset,

        @Schema(
                description =
                        "Patch generated-path patterns per monitored repository. An empty list clears that repository."
                                + " Null leaves all unchanged.")
        @Nullable
        Map<String, List<String>> generatedPaths,

        @Schema(
                requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description = "Whether the workspace default lets a copy appear on the work. Null leaves it unchanged."
                        + " Turning it on with no stored default mode stores Automatic, the mode a default"
                        + " without a choice already has.")
        @Nullable
        Boolean workCopyEnabled) {}
