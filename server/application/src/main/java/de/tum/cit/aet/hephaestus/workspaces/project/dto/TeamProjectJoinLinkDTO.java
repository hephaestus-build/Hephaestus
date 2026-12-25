package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import org.jspecify.annotations.NonNull;

@Schema(
        description = "A team project's join link. A signed-in person who has it can join the team while team mentoring"
                + " is on. While it is off, the link stays, and nobody can join through it")
public record TeamProjectJoinLinkDTO(
        @Schema(description = "The secret part of the link. Put it in the link's fragment, never in its path or query")
        @NonNull
        String token,

        @NonNull Instant createdAt,

        @Schema(description = "The time after which the link no longer works") @NonNull
        Instant expiresAt,

        @Schema(
                description = "Whether only current members of the workspace can join through the link. True when"
                        + " the workspace's members come from a provider roster sync, which would remove a person"
                        + " who joined by the link at its next run",
                requiredMode = RequiredMode.REQUIRED)
        boolean onlyCurrentMembersCanJoin) {
    @Override
    public String toString() {
        return "TeamProjectJoinLinkDTO[token=***, createdAt=" + createdAt + ", expiresAt=" + expiresAt
                + ", onlyCurrentMembersCanJoin=" + onlyCurrentMembersCanJoin + "]";
    }
}
