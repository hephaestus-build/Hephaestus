package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Effort;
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
        @Nullable String key,
        @Nullable String input,
        @Nullable UUID parentId,
        @Nullable Integer attempt,
        @NonNull ReviewStepKind kind,
        @Nullable String practiceSlug,
        @Nullable String phase,
        @Nullable String branch,
        @Nullable String label,
        @NonNull State state,
        @Nullable Model model,
        @Nullable String modelName,
        @Nullable Effort effort,
        @NonNull Instant askedAt,
        @Nullable Instant startedAt,
        @Nullable Instant endedAt,
        @Nullable Long modelCalls,
        @Nullable Long inputTokens,
        @Nullable Long cachedTokens,
        @Nullable Long outputTokens,
        @Nullable ReviewCostDTO cost,
        @Nullable Integer refusedAnswers,
        @Nullable FailureReason failureReason,
        @NonNull ContentState contentState) {

    @Schema(name = "ReviewCallContentState")
    public enum ContentState {
        KEPT,
        DELETED,
        HIDDEN
    }
}
