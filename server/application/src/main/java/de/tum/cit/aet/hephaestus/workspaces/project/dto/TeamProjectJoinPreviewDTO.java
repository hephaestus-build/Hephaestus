package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

@Schema(description = "The team project that a join link leads to, and what joining it means. Reading it joins nothing")
public record TeamProjectJoinPreviewDTO(
        @NonNull UUID teamId,
        @NonNull String name,
        @NonNull TeamProjectJoinWorkspaceDTO workspace,
        @NonNull List<TeamProjectDisclosure> disclosures) {}
