package de.tum.cit.aet.hephaestus.reviews.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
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
        REVIEWS_OFF,
        AUTOMATIC_REVIEWS_OFF,
        NO_MODEL,
        UNOFFERED_CAPABILITIES,
        UNCAPTURABLE_READS,
        COMMENTS_OFF,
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
                StoppedWorkflowsEvidenceDTO.class,
                CommentsOffEvidenceDTO.class,
                ScopeEvidenceDTO.class
            })
    public sealed interface Evidence
            permits RunStallEvidenceDTO,
                    QueueStallEvidenceDTO,
                    StoppedWorkflowsEvidenceDTO,
                    CommentsOffEvidenceDTO,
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
            Double queueP90Seconds)
            implements Evidence {}

    public record StoppedWorkflowsEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "How many active Workflows the problem stops")
            long workflowsStopped,

            @Schema(description = "The keys of the first 20 Workflows") @NonNull
            List<String> workflowKeys)
            implements Evidence {}

    public record CommentsOffEvidenceDTO(
            @Schema(
                    requiredMode = RequiredMode.REQUIRED,
                    description = "Whether they are off for the organization. Only an instance admin can turn that on")
            boolean offForOrganization)
            implements Evidence {}

    public record ScopeEvidenceDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) int selectedRepositories,

            @Schema(requiredMode = RequiredMode.REQUIRED) int selectedPeople)
            implements Evidence {}
}
