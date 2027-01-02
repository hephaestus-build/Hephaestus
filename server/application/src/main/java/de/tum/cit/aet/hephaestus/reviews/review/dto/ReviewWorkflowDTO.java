package de.tum.cit.aet.hephaestus.reviews.review.dto;

import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflowState;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "run-records", propagate = false)
@Schema(description = "A Workflow of a review, and how it ended.")
public record ReviewWorkflowDTO(
        @NonNull String key,

        @Schema(description = "The name in the version that the review uses") @NonNull
        String name,

        @NonNull ReviewWorkflowState state,

        @Schema(
                description = "Why the Workflow has no answer, or why some of its questions have none. Absent where"
                        + " there is no reason, or the reader may not read it")
        @Nullable
        String reason) {}
