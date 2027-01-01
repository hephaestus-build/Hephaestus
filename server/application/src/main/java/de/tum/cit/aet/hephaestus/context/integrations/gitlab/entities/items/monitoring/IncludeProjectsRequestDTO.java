package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The projects to include in what a GitLab connection reads")
public record IncludeProjectsRequestDTO(
        @NonNull @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid ProjectToIncludeDTO> projects) {

    @Schema(description = "One project to include. It is refused if its path now names another project")
    public record ProjectToIncludeDTO(
            @NonNull @NotBlank @Size(max = 20) @Schema(description = "ID of the project in GitLab")
            String nativeId,

            @NonNull @NotBlank @Size(max = 512) @Schema(description = "Path with its groups")
            String path) {}
}
