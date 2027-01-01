package de.tum.cit.aet.hephaestus.learning.catalog.adoption.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param offeredTag the text that the admin read, with the texts of its material */
public record TakeOfferedLearningRequestDTO(
        @JsonProperty(required = true) @NotBlank @Size(max = 64)
        String offeredTag) implements ClosedPracticeInput {}
