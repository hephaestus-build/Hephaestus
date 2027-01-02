package de.tum.cit.aet.hephaestus.learning.entry.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import io.swagger.v3.oas.annotations.media.Schema;

/** An entry of the catalog as a workspace sees it. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record CatalogRefDTO(
        String key,
        LearningKind kind,
        LearningType type,
        String name,

        @Schema(description = "The workspace has it, perhaps with other words or archived")
        boolean taken,

        @Schema(description = "The workspace has an entry of its own with this key, so it cannot take this one")
        boolean keyInUse) {}
