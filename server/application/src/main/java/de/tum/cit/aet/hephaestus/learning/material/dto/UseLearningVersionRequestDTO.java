package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import jakarta.validation.constraints.Positive;

/** @param currentVersion the version that was in use when the admin chose another one */
public record UseLearningVersionRequestDTO(
        @JsonProperty(required = true) @Positive int currentVersion) implements ClosedPracticeInput {}
