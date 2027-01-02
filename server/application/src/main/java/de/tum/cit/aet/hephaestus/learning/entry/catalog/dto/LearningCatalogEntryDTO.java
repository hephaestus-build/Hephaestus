package de.tum.cit.aet.hephaestus.learning.entry.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningCatalog;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** One entry of the catalog with its whole text, and what this release brings. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningCatalogEntryDTO(
        String key,
        LearningKind kind,
        LearningType type,
        LearningCatalog.State state,
        boolean offered,

        @Schema(description = "Send it back with a change. It differs when somebody changed the entry")
        String tag,

        CatalogContentDTO content,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "What this release brings. Null if it has no such entry")
        @Nullable
        CatalogContentDTO released,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "The released text that the changes here started from. Null if nothing was changed here")
        @Nullable
        CatalogContentDTO base) {
    public static LearningCatalogEntryDTO of(LearningCatalog.Entry entry) {
        return new LearningCatalogEntryDTO(
                entry.key(),
                entry.type().kind(),
                entry.type(),
                entry.state(),
                entry.offered(),
                entry.tag(),
                entry.content(),
                entry.released(),
                entry.base());
    }
}
