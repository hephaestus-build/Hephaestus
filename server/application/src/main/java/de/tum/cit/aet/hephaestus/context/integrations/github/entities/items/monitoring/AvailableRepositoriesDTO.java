package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(
        description =
                "The repository with the full name of the search, if the connection can read it and does not include it")
public record AvailableRepositoriesDTO(@NonNull List<AvailableRepositoryDTO> repositories) {

    @Schema(description = "A repository that an admin can include")
    public record AvailableRepositoryDTO(
            @NonNull @Schema(description = "ID of the repository in GitHub")
            String nativeId,

            @NonNull @Schema(description = "Full name, with the owner")
            String name) {}
}
