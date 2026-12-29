package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One step, without its contents. It is what the program of the review says about itself. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewStepDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The job that the step belongs to")
        UUID jobId,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The last attempt of the job that ran the step, counted from 0")
        int attempt,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "The place of the step in the workflow. A run of a workflow and a round of a loop have a number in brackets there, counted"
                                + " over the steps of the review.")
        String path,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The step that this one runs in, or null")
        @Nullable
        String parentPath,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "What the workflow package says that the step does, such as what it reads. Null for a step"
                                + " that the package does not describe")
        @Nullable
        String label,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStepKind kind,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The practice of the review that the step checks. Null for every other step")
        @Nullable
        ReviewStepPracticeDTO practice,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStepView.State state,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Null unless the state is FAILED") @Nullable
        ReviewStepReason reason,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant startedAt,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Null while the step runs, and when its attempt ended before the step")
        @Nullable
        Instant endedAt,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStepContents contents) {}
