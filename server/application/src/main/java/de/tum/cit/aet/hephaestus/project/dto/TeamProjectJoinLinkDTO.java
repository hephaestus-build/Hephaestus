package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;

@Schema(description = "A team project's join link. Any current member of the workspace who has it can join the team")
public record TeamProjectJoinLinkDTO(
        @Schema(description = "The secret part of the link. Put it in the link's fragment, never in its path or query")
        @NonNull
        String token,

        @NonNull Instant createdAt) {}
