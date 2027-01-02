package de.tum.cit.aet.hephaestus.evaluation.traces.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.evaluation.traces.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.evaluation.traces.step.ReviewStepView.Effort;
import de.tum.cit.aet.hephaestus.evaluation.traces.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.evaluation.traces.step.ReviewStepView.Model;
import de.tum.cit.aet.hephaestus.evaluation.traces.step.ReviewStepView.State;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewCostDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewCallDTO(
        @NonNull UUID id,
        @Nullable String key,
        @Nullable UUID parentId,
        @Nullable Integer attempt,
        @NonNull ReviewStepKind kind,
        @NonNull List<String> practiceSlugs,
        @Nullable String phase,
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
