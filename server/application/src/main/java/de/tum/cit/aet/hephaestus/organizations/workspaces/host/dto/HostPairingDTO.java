package de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

@Schema(description = "A new pairing request. The host shows the code; a member types it in Hephaestus")
public record HostPairingDTO(
        @NonNull UUID pairingId,

        @Schema(description = "8 characters; the host may show it as two groups of four") @NonNull
        String userCode,

        @NonNull Instant expiresAt) {}
