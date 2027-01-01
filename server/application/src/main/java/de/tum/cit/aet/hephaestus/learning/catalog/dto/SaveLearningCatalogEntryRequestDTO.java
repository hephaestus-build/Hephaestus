package de.tum.cit.aet.hephaestus.learning.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record SaveLearningCatalogEntryRequestDTO(
        @JsonProperty(required = true) @NotNull LearningKind kind,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "The tag of the entry that the admin edited, or null to add an entry")
        @JsonProperty(required = true)
        @Nullable
        @Size(min = 1, max = 64)
        String tag,

        @JsonProperty(required = true) @NotNull @Valid CatalogContentDTO content)
        implements ClosedPracticeInput {}
