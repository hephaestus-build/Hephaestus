package de.tum.cit.aet.hephaestus.learning.entry.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningCatalog;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** One entry in the list of the instance admins. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningCatalogItemDTO(
        String key,
        LearningKind kind,
        LearningType type,
        String name,
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String color,

        List<String> helpedBy,
        LearningCatalog.State state,

        @Schema(description = "Workspaces can take it, and a new workspace gets it")
        boolean offered,

        @Schema(description = "Send it back with a change. It differs when somebody changed the entry")
        String tag) {
    public static LearningCatalogItemDTO of(LearningCatalog.Entry entry) {
        var content = entry.content();
        return new LearningCatalogItemDTO(
                entry.key(),
                entry.type().kind(),
                entry.type(),
                content.text().name(),
                content.text().summary(),
                content.icon(),
                content.color(),
                content.helpedBy(),
                entry.state(),
                entry.offered(),
                entry.tag());
    }
}
