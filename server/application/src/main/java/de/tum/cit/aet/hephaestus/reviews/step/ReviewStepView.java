package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

public record ReviewStepView(
        UUID id,
        UUID jobId,
        String key,
        String input,
        int attempt,
        @Nullable UUID parentId,
        ReviewStepKind kind,
        @Nullable String practiceSlug,
        @Nullable String phase,
        @Nullable String branch,
        @Nullable Model model,
        @Nullable String modelName,
        @Nullable Effort effort,
        State state,
        Instant askedAt,
        @Nullable Instant startedAt,
        @Nullable Instant endedAt,
        long modelCalls,
        long inputTokens,
        long cachedTokens,
        long outputTokens,
        @Nullable ReviewCostDTO cost,
        int refusedAnswers,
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
        QUICK,
        STRONG
    }

    @Schema(name = "ReviewCallEffort")
    public enum Effort {
        LOW,
        MEDIUM,
        HIGH
    }

    @Schema(name = "ReviewCallFailureReason")
    public enum FailureReason {
        NOT_CAPTURED,
        NOT_READ,
        NO_ACCESS,
        MODEL_FAILED,
        TIME,
        BUDGET,
        LIMIT,
        WORKFLOW_FAILED,
        PROVIDER_AWAY,
        INTERRUPTED
    }
}
