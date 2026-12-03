package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        description = "A team project's join link. Any signed-in person who has it can join the team until it expires"
                + " or is revoked. A person who is not a member of the workspace becomes a member too")
public record TeamProjectJoinLinkDTO(
        @Schema(description = "The secret part of the link. Put it in the link's fragment, never in its path or query")
        @NonNull
        String token,

        @NonNull Instant createdAt,

        @Schema(description = "When the link stops working; absent for a link that works until it is revoked")
        @Nullable
        Instant expiresAt) {}
