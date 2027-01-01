package de.tum.cit.aet.hephaestus.learning.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.ValidLearningKey;
import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** What the catalog says about one competency or one material. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CatalogContentDTO(
        @JsonProperty(required = true) @NotNull @Valid LearningContentDTO text,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "Only of a competency")
        @JsonProperty(required = true)
        @Nullable
        @Size(min = 1, max = 64)
        @Storable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "Only of a competency")
        @JsonProperty(required = true)
        @Nullable
        @Size(min = 1, max = 32)
        @Storable
        String color,

        @Schema(description = "The keys of the material that explains a competency, in order")
        @JsonProperty(required = true)
        @NotNull
        @Size(max = 200)
        List<@NotNull @ValidLearningKey String> material) {
    public CatalogContentDTO {
        material = List.copyOf(material);
    }
}
