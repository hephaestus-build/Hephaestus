package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Current problems with review operation or workspace configuration")
public record ReviewHealthDTO(@NonNull List<Problem> problems) {
    public ReviewHealthDTO {
        problems = List.copyOf(problems);
    }

    @Schema(name = "ReviewHealthProblemDTO")
    public record Problem(
            @NonNull Code code,
            @NonNull Severity severity,
            @NonNull Evidence evidence,
            @NonNull String drillDown) {}

    @Schema(name = "ReviewHealthCode")
    public enum Code {
        RUN_STALLED,
        QUEUE_STALLED,
        QUEUE_HELD_FOR_BUDGET,
        REVIEWS_OFF,
        AUTOMATIC_REVIEWS_OFF,
        NO_MODEL,
        UNOFFERED_CAPABILITIES,
        UNCAPTURABLE_READS,
        DELIVERY_PAUSED,
        FEEDBACK_OFF,
        NOTHING_IN_SCOPE
    }

    @Schema(name = "ReviewHealthSeverity")
    public enum Severity {
        CRITICAL,
        WARNING
    }

    @Schema(
            name = "ReviewHealthEvidenceDTO",
            oneOf = {
                RunStallEvidenceDTO.class,
                QueueStallEvidenceDTO.class,
                QueueBudgetEvidenceDTO.class,
                StoppedPracticesEvidenceDTO.class,
                DeliveryEvidenceDTO.class,
                FeedbackModeEvidenceDTO.class,
                ScopeEvidenceDTO.class
            })
    public sealed interface Evidence
            permits RunStallEvidenceDTO,
                    QueueStallEvidenceDTO,
                    QueueBudgetEvidenceDTO,
                    StoppedPracticesEvidenceDTO,
                    DeliveryEvidenceDTO,
                    FeedbackModeEvidenceDTO,
                    ScopeEvidenceDTO {}

    public record RunStallEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long stalledRuns) implements Evidence {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record QueueStallEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long waiting,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "How long the oldest waiting review has waited, among the reviews that the reader"
                            + " may read. Null when none of them waits. A waiting board review"
                            + " counts in waiting, but not here.")
            @Nullable
            Double oldestWaitSeconds,

            @Schema(requiredMode = RequiredMode.REQUIRED) long finishedLastHour,

            @Schema(requiredMode = RequiredMode.REQUIRED) @Nullable
            Double queueP90Seconds,

            @Schema(requiredMode = RequiredMode.REQUIRED) @Nullable
            DispatchHoldEvidenceDTO dispatch)
            implements Evidence {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record DispatchHoldEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long starting,
            @Schema(requiredMode = RequiredMode.REQUIRED) long admitted,
            @Schema(requiredMode = RequiredMode.REQUIRED) long full,
            @Schema(requiredMode = RequiredMode.REQUIRED) long congested,
            @Schema(requiredMode = RequiredMode.REQUIRED) long spacing) {}

    public record QueueBudgetEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long heldForBudget) implements Evidence {}

    public record StoppedPracticesEvidenceDTO(
            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "How many practices the problem stops, of those that Hephaestus reviews")
            long practicesStopped,

            @Schema(description = "The slugs of the first 20 of them") @NonNull
            List<String> slugs)
            implements Evidence {}

    public record DeliveryEvidenceDTO(@NonNull PracticeDeliveryStatus deliveryStatus) implements Evidence {}

    public record FeedbackModeEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long practicesInUse,
            @Schema(requiredMode = RequiredMode.REQUIRED) long practicesOff)
            implements Evidence {}

    public record ScopeEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) int selectedRepositories,

            @Schema(requiredMode = RequiredMode.REQUIRED) int selectedPeople)
            implements Evidence {}
}
