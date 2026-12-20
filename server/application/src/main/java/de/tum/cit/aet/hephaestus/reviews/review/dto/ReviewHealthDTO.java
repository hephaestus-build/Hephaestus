package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.platform.counts.PeopleCount;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeDeliveryStatus;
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
        QUEUE_STALLED,
        QUEUE_HELD_FOR_BUDGET,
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
                QueueStallEvidenceDTO.class,
                QueueBudgetEvidenceDTO.class,
                DeliveryEvidenceDTO.class,
                FeedbackModeEvidenceDTO.class,
                ScopeEvidenceDTO.class
            })
    public sealed interface Evidence
            permits QueueStallEvidenceDTO,
                    QueueBudgetEvidenceDTO,
                    DeliveryEvidenceDTO,
                    FeedbackModeEvidenceDTO,
                    ScopeEvidenceDTO {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record QueueStallEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long waiting,

            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "How long the oldest waiting review has waited, among the reviews that the reader"
                            + " may read. Null when none of them waits. A waiting team review that the reader may"
                            + " not read counts in waiting, but not here.")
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

    public record DeliveryEvidenceDTO(@NonNull PracticeDeliveryStatus deliveryStatus) implements Evidence {}

    public record FeedbackModeEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long practicesInUse,
            @Schema(requiredMode = RequiredMode.REQUIRED) long practicesOff)
            implements Evidence {}

    public record ScopeEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) int selectedRepositories,

            @PeopleCount(exactBecause = "Workspace admins can see who is selected in the member list.")
            @Schema(requiredMode = RequiredMode.REQUIRED)
            int selectedPeople)
            implements Evidence {}
}
