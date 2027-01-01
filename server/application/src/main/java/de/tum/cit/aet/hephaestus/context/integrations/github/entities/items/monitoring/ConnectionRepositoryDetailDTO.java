package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "One repository of a GitHub connection, and what its end does")
public record ConnectionRepositoryDetailDTO(
        @NonNull ConnectionRepositoryDTO repository,
        @NonNull RepositoryEndingDTO ending) {

    @Schema(description = "What the end of a repository removes and keeps")
    public record RepositoryEndingDTO(
            @NonNull @Schema(description = "Codes of the types of work that are removed from Hephaestus")
            List<String> removes,

            @NonNull @Schema(description = "What stays, in sentences")
            List<String> keeps) {}
}
