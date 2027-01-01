package de.tum.cit.aet.hephaestus.context.connections.integrations;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a tool says now about the stored token of one connection. It never contains the token. */
@Schema(description = "Live state of the stored token of a connection")
public record ConnectionTokenStateDTO(
        @NonNull
        @Schema(
                description =
                        "Whether the provider still accepts the stored token. False means revoked, expired or rejected.")
        Boolean accepted,

        @Schema(
                description =
                        "Permissions that Hephaestus requests and the token does not have, sorted. Empty when it has each one. Absent if the provider does not name them or refuses the token.")
        @Nullable
        List<String> missingPermissions,

        @Schema(description = "The token's name at the provider. Absent if the token cannot read its own description.")
        @Nullable
        String name,

        @Schema(description = "Last four characters of the token, as the provider reports them") @Nullable
        String last4,

        @Schema(description = "When the token expires. Absent for a token without an expiry.") @Nullable
        Instant expiresAt,

        @Schema(description = "When the provider last saw the token used") @Nullable
        Instant lastActiveAt) {}
