package de.tum.cit.aet.hephaestus.learning.catalog.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record SetCatalogOfferedRequestDTO(
        @JsonProperty(required = true) @NotBlank @Size(max = 64)
        String tag,

        @JsonProperty(required = true) @NotNull Boolean offered)
        implements ClosedPracticeInput {}
