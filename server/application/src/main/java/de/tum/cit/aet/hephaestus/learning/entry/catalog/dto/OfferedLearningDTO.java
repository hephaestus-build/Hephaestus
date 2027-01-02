package de.tum.cit.aet.hephaestus.learning.entry.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** An entry of the catalog with its whole text. An admin reads it before people do. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record OfferedLearningDTO(
        String key,
        LearningKind kind,
        LearningType type,
        boolean taken,
        boolean keyInUse,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String color,

        ShownTextDTO text,

        @Schema(
                description =
                        "Stands for this text and the texts of everything that comes with it. Send it when you take the entry")
        String offeredTag,

        @Schema(description = "What helps with it, in order. Each one has its own text to read")
        List<CatalogRefDTO> helpedBy) {}
