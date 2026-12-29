package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

public record ReviewStepView(
        UUID id,
        UUID jobId,
        String key,
        int attempt,
        @Nullable UUID parentId,
        ReviewStepKind kind,
        List<String> practiceSlugs,
        @Nullable String phase,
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
        @Nullable JsonNode content,
        boolean privateCall,
        boolean hasContent) {

    @Schema(name = "ReviewCallState")
    public enum State implements Lifecycle<State> {
        RUNNING,
        SUCCEEDED,
        FAILED,
        STOPPED;

        /** A later attempt asks again for a call that gave no answer. An answer stands. */
        @Override
        public boolean canTransitionTo(State next) {
            return switch (this) {
                case RUNNING -> true;
                case FAILED, STOPPED -> next == RUNNING;
                case SUCCEEDED -> false;
            };
        }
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
        NO_ACCESS,
        MODEL_FAILED,
        TIME,
        BUDGET,
        LIMIT,
        WORKFLOW_FAILED,
        PROVIDER_AWAY,
        INTERRUPTED;

        public boolean reportedByWorkflow() {
            return this != PROVIDER_AWAY && this != INTERRUPTED;
        }
    }
}
