package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewCallDetailDTO(
        @JsonUnwrapped ReviewCallDTO call,
        @Nullable AskedDTO asked,
        @NonNull List<ToolCallDTO> did,
        @Nullable JsonNode answer,
        @NonNull List<PlaceDTO> places,
        @NonNull List<RefusedAnswerDTO> refused,
        @Nullable FailureDTO failure,
        @NonNull List<LogLineDTO> log,
        @NonNull List<ReadSourceDTO> read) {

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AskedDTO(
            String prompt,
            @Nullable JsonNode data,
            List<PartDTO> parts,
            boolean truncated,
            @Nullable Boolean decides) {}

    public record PartDTO(String title, List<String> sources, List<String> paths, long characters) {}

    public record ToolCallDTO(long at, String tool, String on, String result) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlaceDTO(
            String path,
            int line,
            int endLine,
            String quote,
            String source,
            @Nullable Boolean removed,
            @Nullable String label,
            boolean added,
            @Nullable UUID from) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record RefusedAnswerDTO(long at, @Nullable JsonNode answer, List<String> reasons) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record FailureDTO(
            @NonNull FailureReason reason,
            @NonNull String message,
            @Nullable String at) {}

    public record LogLineDTO(long at, String text) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ReadSourceDTO(
            String source, String state, @Nullable String leftOut, List<String> gaps) {}
}
