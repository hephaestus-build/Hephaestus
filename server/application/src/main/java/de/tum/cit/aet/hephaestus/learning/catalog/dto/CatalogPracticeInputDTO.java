package de.tum.cit.aet.hephaestus.learning.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.learning.version.dto.ValidPracticeSlug;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CatalogPracticeInputDTO(
        @JsonProperty(required = true) @ValidPracticeSlug String slug,
        @JsonUnwrapped @NotNull @Valid CatalogPracticeUpdateDTO content)
        implements ClosedPracticeInput {}
