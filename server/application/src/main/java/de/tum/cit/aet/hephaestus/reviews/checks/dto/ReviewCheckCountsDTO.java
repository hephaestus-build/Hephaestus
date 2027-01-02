package de.tum.cit.aet.hephaestus.reviews.checks.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.modulith.NamedInterface;

@JsonInclude(JsonInclude.Include.ALWAYS)
@NamedInterface(name = "run-records", propagate = false)
public record ReviewCheckCountsDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int met,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int partlyMet,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int notMet,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int doesNotApply,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int couldNotDetermine,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Answers without a verdict, such as a measurement")
        int answered) {}
