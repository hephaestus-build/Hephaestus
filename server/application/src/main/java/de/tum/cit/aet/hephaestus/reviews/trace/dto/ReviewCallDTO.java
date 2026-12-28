package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Model;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.State;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewCallDTO(
        @NonNull UUID id,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        UUID parentId,

        @NonNull ReviewStepKind kind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String practiceSlug,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String phase,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String label,

        @NonNull State state,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Model model,

        @NonNull Instant startedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant endedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long inputTokens,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long outputTokens,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        FailureReason failureReason,

        @NonNull ContentState contentState) {

    @Schema(name = "ReviewCallContentState")
    public enum ContentState {
        KEPT,
        DELETED,
        HIDDEN
    }
}
