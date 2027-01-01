package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What happened to each project of a request to include some, in the order of the request")
public record IncludedProjectsDTO(@NonNull List<IncludedProjectDTO> results) {

    @Schema(description = "One project of the request, included or refused")
    public record IncludedProjectDTO(
            @NonNull @Schema(description = "ID of the project in GitLab")
            String nativeId,

            @Nullable @Schema(description = "The included project; absent if it was refused")
            ConnectionProjectDTO project,

            @Nullable @Schema(description = "Why it was refused, in one sentence; absent if it is included")
            String refusal) {}
}
