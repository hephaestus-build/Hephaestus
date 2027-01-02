package de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;

@Schema(description = "The session of a paired editor host. The tokens travel only in this body.")
public record HostSessionDTO(
        @Schema(description = "Sent as Authorization: Bearer on every host call") @NonNull
        String accessToken,

        @NonNull Instant accessTokenExpiresAt,

        @Schema(description = "Rotates at each refresh; keep only the newest") @NonNull
        String refreshToken,

        @Schema(description = "When the session ends unless it is refreshed; never later than 90 days after pairing")
        @NonNull
        Instant sessionExpiresAt) {

    @Override
    public String toString() {
        return "HostSessionDTO";
    }
}
