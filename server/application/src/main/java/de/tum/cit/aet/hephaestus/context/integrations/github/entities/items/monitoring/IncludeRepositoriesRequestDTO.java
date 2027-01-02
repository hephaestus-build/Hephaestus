package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The repositories to include in what a GitHub connection reads")
public record IncludeRepositoriesRequestDTO(
        @NonNull @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid RepositoryToIncludeDTO> repositories) {

    @Schema(description = "One repository to include. It is refused if its name now names another repository")
    public record RepositoryToIncludeDTO(
            @NonNull @NotBlank @Size(max = 20) @Schema(description = "ID of the repository in GitHub")
            String nativeId,

            @NonNull @NotBlank @Size(max = 200) @Schema(description = "Full name, with the owner")
            String name) {}
}
