package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.practices.version.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;
import jakarta.validation.constraints.NotNull;
import java.util.Map;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record AcceptCatalogPracticeReleaseRequestDTO(
        @JsonProperty(required = true) @NotNull Map<PracticeDefinitionField, @NotNull PracticeReleaseChoice> choices,
        @JsonProperty(required = true) @NotNull PracticeReleaseChoice workflowChoice)
        implements ClosedPracticeInput {
    public AcceptCatalogPracticeReleaseRequestDTO {
        choices = Map.copyOf(choices);
    }
}
