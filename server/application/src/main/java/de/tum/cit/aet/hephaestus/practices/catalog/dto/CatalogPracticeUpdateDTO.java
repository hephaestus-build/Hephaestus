package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.practices.version.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeDefinitionInputDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.ValidPracticeKind;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CatalogPracticeUpdateDTO(
        @JsonProperty(required = true) @ValidPracticeKind String kind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @JsonProperty(required = true) @Nullable
        String groupSlug,

        @JsonProperty(required = true) @NotNull @Valid PracticeDefinitionInputDTO definition,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
        @JsonProperty(required = true)
        @Nullable
        @PositiveOrZero
        Integer position,

        @Schema(description = "A replacement package. Omit to keep the current package.") @Nullable
        FolderWorkflow workflow,

        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, description = "Remove the package and use Standard.")
        boolean useStandard)
        implements ClosedPracticeInput {
    public CatalogPracticeUpdateDTO(
            String kind,
            @Nullable String groupSlug,
            PracticeDefinitionInputDTO definition,
            @Nullable Integer position) {
        this(kind, groupSlug, definition, position, null, false);
    }
}
