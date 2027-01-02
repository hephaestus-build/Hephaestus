package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The repositories that a GitHub connection includes")
public record ConnectionRepositoryListDTO(
        @NonNull List<ConnectionRepositoryDTO> repositories,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "Whether the repositories are chosen in GitHub, because the connection uses the GitHub"
                        + " App. Then none can be included or ended here")
        boolean chosenInGitHub) {}
