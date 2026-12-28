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
        @Nullable UUID parentId,
        @NonNull ReviewStepKind kind,
        @Nullable String practiceSlug,
        @Nullable String phase,
        @Nullable String label,
        @NonNull State state,
        @Nullable Model model,
        @NonNull Instant startedAt,
        @Nullable Instant endedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long inputTokens,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long outputTokens,
        @Nullable FailureReason failureReason,
        @NonNull ContentState contentState) {

    @Schema(name = "ReviewCallContentState")
    public enum ContentState {
        KEPT,
        DELETED,
        HIDDEN
    }
}
