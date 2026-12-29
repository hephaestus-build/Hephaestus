package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDTO.ContentState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The newest failed workflow steps that explain why items have no result, and the count before the limit. */
public record ReviewFailuresDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long total,
        @NonNull List<FailedStepDTO> steps) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FailedStepDTO(
            @NonNull UUID id,
            @NonNull FailureReason reason,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long itemCount,

            @NonNull ContentState contentState,
            @Nullable String message,
            @Nullable String at) {}
}
