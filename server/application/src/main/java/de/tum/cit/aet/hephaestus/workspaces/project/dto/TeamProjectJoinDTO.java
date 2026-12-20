package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

@Schema(description = "The team project that the person is a member of now, and what that means")
public record TeamProjectJoinDTO(
        @NonNull UUID teamId,
        @NonNull String name,
        @NonNull TeamProjectJoinWorkspaceDTO workspace,

        @Schema(description = "When this membership began; the same on every repeat of the join") @NonNull
        Instant joinedAt,

        @NonNull List<TeamProjectDisclosure> disclosures) {}
