package de.tum.cit.aet.hephaestus.learning.catalog.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param tag of the entry as the admin saw it */
public record CatalogTagRequestDTO(
        @JsonProperty(required = true) @NotBlank @Size(max = 64)
        String tag) implements ClosedPracticeInput {}
