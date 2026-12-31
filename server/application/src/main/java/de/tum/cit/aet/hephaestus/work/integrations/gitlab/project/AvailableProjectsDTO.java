package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "One page of the projects that the connection can read and does not include")
public record AvailableProjectsDTO(
        @NonNull List<AvailableProjectDTO> projects,

        @Nullable
        @Schema(description = "Send it back for the next page; absent on the last one. A page can be empty before it")
        String cursor) {

    @Schema(description = "A project that an admin can include")
    public record AvailableProjectDTO(
            @NonNull @Schema(description = "ID of the project in GitLab")
            String nativeId,

            @NonNull @Schema(description = "Path with its groups")
            String path,

            @NonNull @Schema(description = "Path of the group that holds it")
            String group) {}
}
