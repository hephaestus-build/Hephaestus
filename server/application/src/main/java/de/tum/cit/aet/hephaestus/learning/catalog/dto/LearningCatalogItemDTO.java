package de.tum.cit.aet.hephaestus.learning.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.catalog.LearningCatalog;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** One entry in the list of the instance admins. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningCatalogItemDTO(
        String key,
        LearningKind kind,
        String name,
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String color,

        List<String> material,
        LearningCatalog.State state,

        @Schema(description = "Workspaces can take it, and a new workspace gets it")
        boolean offered,

        @Schema(description = "Send it back with a change. It differs when somebody changed the entry")
        String tag) {
    public static LearningCatalogItemDTO of(LearningCatalog.Entry entry) {
        var content = entry.content();
        return new LearningCatalogItemDTO(
                entry.key(),
                entry.kind(),
                content.text().name(),
                content.text().summary(),
                content.icon(),
                content.color(),
                content.material(),
                entry.state(),
                entry.offered(),
                entry.tag());
    }
}
