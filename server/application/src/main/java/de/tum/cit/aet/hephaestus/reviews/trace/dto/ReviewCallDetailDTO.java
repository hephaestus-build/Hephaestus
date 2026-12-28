package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewCallDetailDTO(
        @JsonUnwrapped ReviewCallDTO call,
        @Nullable JsonNode answer,
        @NonNull List<RefusedAnswerDTO> refused,
        @Nullable FailureDTO failure,
        @NonNull List<String> log) {

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record RefusedAnswerDTO(
            @Nullable JsonNode answer, @NonNull String reason) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record FailureDTO(
            @NonNull FailureReason reason,
            @NonNull String message,
            @Nullable String at) {}
}
