package de.tum.cit.aet.hephaestus.learning.entry.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** An entry of the catalog with what it is about. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CatalogItemDTO(
        String key,
        LearningKind kind,
        LearningType type,
        String name,
        boolean taken,
        boolean keyInUse,
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String color,

        @Schema(description = "What helps with it, in order")
        List<CatalogRefDTO> helpedBy) {}
