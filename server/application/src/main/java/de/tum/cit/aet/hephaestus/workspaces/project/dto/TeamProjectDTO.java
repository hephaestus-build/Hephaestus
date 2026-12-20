package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A team project as a workspace admin sees it: that it exists and who is in it, never its work")
public record TeamProjectDTO(
        @NonNull UUID id,
        @NonNull String name,
        @NonNull List<TeamProjectMemberDTO> members,

        @Schema(description = "The team's standing review setup, left out while it has none") @Nullable
        TeamProjectReviewSetupDTO reviewSetup) {}
