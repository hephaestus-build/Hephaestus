package de.tum.cit.aet.hephaestus.reviews.trace.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** One step with its contents. The contents can quote the reviewed work. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewStepDetailDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewStepDTO step,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "What the round of the loop is about, such as a file path. Null when the step is no round,"
                                + " and unless contents is STORED.")
        @Nullable
        String loopKey,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "What the step gave back: any JSON value. Null when the step gave back null or did not"
                        + " succeed, and unless contents is STORED.")
        @Nullable
        JsonNode output,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "One line of the program about a failure. Null unless the step failed and contents is STORED.")
        @Nullable
        String error) {}
