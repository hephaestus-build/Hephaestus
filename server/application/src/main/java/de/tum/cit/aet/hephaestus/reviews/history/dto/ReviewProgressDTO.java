package de.tum.cit.aet.hephaestus.reviews.history.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * How far an item review got. A queued review that answered some of its Workflows waits to continue, and not for its first
 * start. The count tells the two apart.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(description = "How far an item review got")
public record ReviewProgressDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "Workflows of the review that ended, with an answer or with a recorded reason. For a test,"
                                + " its practices.")
        int practicesEnded,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Workflows of the review. For a test, its practices.")
        int practicesTotal,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The review answered some of its Workflows, and waits to continue with the rest")
        boolean continuing,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStage stage) {}
