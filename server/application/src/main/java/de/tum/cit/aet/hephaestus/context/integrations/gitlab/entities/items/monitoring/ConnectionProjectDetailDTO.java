package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "One project of a GitLab connection, and what its end does")
public record ConnectionProjectDetailDTO(
        @NonNull ConnectionProjectDTO project, @NonNull ProjectEndingDTO ending) {

    @Schema(description = "What the end of a project removes and keeps")
    public record ProjectEndingDTO(
            @NonNull @Schema(description = "Codes of the types of work that are removed from Hephaestus")
            List<String> removes,

            @NonNull @Schema(description = "What stays, in sentences")
            List<String> keeps) {}
}
