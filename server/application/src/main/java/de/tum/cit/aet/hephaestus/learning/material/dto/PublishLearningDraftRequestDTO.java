package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.platform.web.ClosedInput;
import jakarta.validation.constraints.Positive;

public record PublishLearningDraftRequestDTO(
        @JsonProperty(required = true) @Positive int expectedRevision) implements ClosedInput {}
