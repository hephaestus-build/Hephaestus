package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * How far an item review got. A queued review that ended some of its practices waits to continue, and not for its first
 * start. The count tells the two apart.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(description = "How far an item review got")
public record ReviewProgressDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Practices that the review ended for each person, with a result or a recorded reason.")
        int practicesEnded,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Practices that the review's attempts work on. A practice decided before the first"
                        + " attempt, such as one withheld for readiness, is not counted.")
        int practicesTotal,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "An attempt ended some of the practices, and the review waits to continue with the" + " rest")
        boolean continuing,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStage stage) {}
