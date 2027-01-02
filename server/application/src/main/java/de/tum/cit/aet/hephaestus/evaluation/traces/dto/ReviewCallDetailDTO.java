package de.tum.cit.aet.hephaestus.evaluation.traces.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import de.tum.cit.aet.hephaestus.evaluation.traces.step.ReviewStepView.FailureReason;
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
        @Nullable FactsDTO facts) {

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AskedDTO(
            @Nullable String prompt,
            @Nullable JsonNode data,
            List<PartDTO> parts,
            boolean truncated,
            @Nullable String workflow,
            List<String> practices,
            List<String> people,
            @Nullable JsonNode args) {}

    public record PartDTO(String title, List<String> sources, List<String> paths, long characters) {}

    public record ToolCallDTO(
            long at, String tool, String on, @Nullable Boolean failed) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlaceDTO(
            String path,
            int line,
            int endLine,
            String quote,
            String source,
            @Nullable String label,
            @Nullable String change,
            @Nullable String by,
            @Nullable UUID call) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record RefusedAnswerDTO(long at, @Nullable JsonNode answer, String reason) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record FailureDTO(
            @NonNull FailureReason reason,
            @NonNull String message,
            @Nullable String at) {}

    public record LogLineDTO(long at, String text) {}

    public record FactsDTO(List<ReadSourceDTO> read, AgentFactsDTO agents, List<String> notCaptured) {}

    public record ReadSourceDTO(String source, long read, long of, List<String> missed) {}

    public record AgentFactsDTO(long asked, long failed) {}
}
