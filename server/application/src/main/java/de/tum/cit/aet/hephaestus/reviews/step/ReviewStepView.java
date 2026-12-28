package de.tum.cit.aet.hephaestus.reviews.step;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

public record ReviewStepView(
        UUID id,
        UUID jobId,
        @Nullable UUID parentId,
        ReviewStepKind kind,
        @Nullable String practiceSlug,
        @Nullable Model model,
        State state,
        Instant startedAt,
        @Nullable Instant endedAt,
        long inputTokens,
        long outputTokens,
        @Nullable FailureReason failureReason,
        @Nullable JsonNode content) {

    @Schema(name = "ReviewCallState")
    public enum State {
        RUNNING,
        SUCCEEDED,
        FAILED,
        STOPPED
    }

    @Schema(name = "ReviewCallModel")
    public enum Model {
        @JsonProperty("quick")
        QUICK,
        @JsonProperty("strong")
        STRONG
    }

    @Schema(name = "ReviewCallFailureReason")
    public enum FailureReason {
        NOT_CAPTURED,
        NO_ACCESS,
        MODEL_FAILED,
        TIME,
        BUDGET,
        LIMIT,
        WORKFLOW_FAILED
    }
}
