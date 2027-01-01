package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record SaveLearningDraftRequestDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "The revision of the draft that the admin edited, or null to start a draft")
        @JsonProperty(required = true)
        @Nullable
        @Positive
        Integer expectedRevision,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "The version in use that a new draft starts from. Null to save a draft that exists")
        @JsonProperty(required = true)
        @Nullable
        @Positive
        Integer currentVersion,

        @JsonProperty(required = true) @NotNull @Valid LearningContentDTO content)
        implements ClosedPracticeInput {}
