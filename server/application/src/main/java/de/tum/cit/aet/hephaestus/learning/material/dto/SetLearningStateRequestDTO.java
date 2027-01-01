package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import jakarta.validation.constraints.NotNull;

public record SetLearningStateRequestDTO(
        @JsonProperty(required = true) @NotNull LearningState state) implements ClosedPracticeInput {}
