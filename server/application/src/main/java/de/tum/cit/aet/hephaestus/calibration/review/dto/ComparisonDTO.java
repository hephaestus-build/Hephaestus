package de.tum.cit.aet.hephaestus.calibration.review.dto;

import de.tum.cit.aet.hephaestus.reviews.review.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One test of each version on the same saved work, in the order of the request. */
@Schema(name = "PracticeComparisonDTO")
public record ComparisonDTO(
        @NonNull UUID comparisonId,
        @NonNull SavedCaseDTO saved,
        @NonNull Instant startedAt,
        @NonNull List<Test> tests) {
    /** @param model the model that the test called, once it called one */
    @Schema(name = "ComparisonTestDTO")
    public record Test(
            @NonNull UUID reviewId,
            @NonNull String practiceVersionId,
            int version,
            @Nullable String model,
            @NonNull String state,
            @Nullable String reason,
            @Nullable Long elapsedSeconds,
            @Nullable BigDecimal cost,
            @Nullable TrialOutcomeDTO outcome,
            @NonNull List<TrialQuestionAnswerDTO> questions) {
        public static Test of(TrialDTO trial, @Nullable String model, @Nullable BigDecimal cost) {
            var outcome = trial.outcome();
            var state = switch (trial.status()) {
                case QUEUED -> "queued";
                case RUNNING -> "running";
                case COMPLETE -> outcome == null ? "incomplete" : "finished";
                case PARTIAL, FAILED, CANCELLED -> "incomplete";
            };
            var stop = trial.stopReason();
            if (stop == ReviewStopReason.BUDGET || stop == ReviewStopReason.USAGE_UNVERIFIABLE) state = "budget";
            else if (stop == ReviewStopReason.READINESS_REFUSED || stop == ReviewStopReason.AUTHORITY_CHANGED)
                state = "blocked";
            var reason = trial.outcomeRemoved()
                    ? "REPORT_REMOVED"
                    : Objects.toString(trial.withheldReason(), stop == null ? null : stop.name());
            if (reason == null && state.equals("incomplete")) reason = "NO_RESULT";
            var elapsed = trial.completedAt() == null
                    ? null
                    : Duration.between(trial.createdAt(), trial.completedAt()).toSeconds();
            boolean finished = state.equals("finished");
            return new Test(
                    trial.id(),
                    trial.practiceVersionId(),
                    trial.practiceVersionNumber(),
                    model,
                    state,
                    reason,
                    elapsed,
                    cost,
                    finished ? outcome : null,
                    finished ? trial.questions() : List.of());
        }
    }
}
