package de.tum.cit.aet.hephaestus.reviews.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The workspaces of the caller that know a piece of work, by workspace name")
public record WorkAcrossWorkspacesDTO(
        @NonNull List<WorkInWorkspaceDTO> workspaces,

        @Schema(
                description = "The workspaces of the caller that could not be asked. Whether they know the work is"
                        + " not known")
        @NonNull
        List<WorkInWorkspaceDTO.WorkspaceRefDTO> unavailable) {
    public WorkAcrossWorkspacesDTO {
        workspaces = List.copyOf(workspaces);
        unavailable = List.copyOf(unavailable);
    }
}
