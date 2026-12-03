package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Future;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@Schema(description = "How long a new team project join link works")
public record CreateTeamProjectJoinLinkRequestDTO(
        @Schema(description = "When the link stops working. Leave it out for a link that works until it is revoked")
        @Future
        @Nullable
        Instant expiresAt) {}
