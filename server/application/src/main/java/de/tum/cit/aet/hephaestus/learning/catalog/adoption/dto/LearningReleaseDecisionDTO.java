package de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** The two texts that the admin compared. */
public record LearningReleaseDecisionDTO(
        @JsonProperty(required = true) @NotNull @Positive Integer currentVersion,

        @JsonProperty(required = true) @NotBlank @Size(max = 64)
        String offeredTag)
        implements ClosedPracticeInput {}
