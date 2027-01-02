package de.tum.cit.aet.hephaestus.learning.entry.catalog.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.platform.web.ClosedInput;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param offeredTag the text that the admin read, with the texts of everything that comes with it */
public record TakeOfferedLearningRequestDTO(
        @JsonProperty(required = true) @NotBlank @Size(max = 64)
        String offeredTag) implements ClosedInput {}
