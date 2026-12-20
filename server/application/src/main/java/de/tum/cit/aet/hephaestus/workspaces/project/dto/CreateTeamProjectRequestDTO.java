package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import de.tum.cit.aet.hephaestus.platform.web.ReadableName;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

public record CreateTeamProjectRequestDTO(
        @Schema(
                description = "A label for the team, at most 100 characters. Spaces around it are removed. Do not put"
                        + " personal data in it.")
        @NonNull
        @NotNull
        @TeamProjectName
        String name,

        @Schema(
                description =
                        "A new id for each team to create. The same id and name again answers with the same team.")
        @NonNull
        @NotNull
        UUID requestKey) {
    public CreateTeamProjectRequestDTO {
        // A body without a name reaches here as null, which validation refuses afterwards.
        if (name != null) name = ReadableName.Validator.trim(name);
    }
}
