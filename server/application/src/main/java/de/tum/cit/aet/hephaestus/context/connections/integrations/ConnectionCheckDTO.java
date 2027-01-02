package de.tum.cit.aet.hephaestus.context.connections.integrations;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What a tool says now about the stored credential of one connection. It never contains the credential. */
@Schema(description = "What the provider says now about the access of a connection")
public record ConnectionCheckDTO(
        @NonNull
        @Schema(
                description =
                        "Whether the provider still accepts the stored access. False means revoked, expired, suspended or rejected.")
        Boolean accepted,

        @Schema(
                description =
                        "Permissions that Hephaestus needs and the connection does not have, sorted. Empty when it has each one. Absent if the provider does not name them or refuses the access.")
        @Nullable
        List<String> missingPermissions,

        @Schema(
                description =
                        "Whether the provider lets this connection write. The check does not write to find out. Absent if the provider does not say.")
        @Nullable
        Boolean canWrite,

        @Schema(description = "The token's name at the provider. Absent if the provider does not tell it.") @Nullable
        String name,

        @Schema(description = "Last four characters of the token, as the provider reports them") @Nullable
        String last4,

        @Schema(description = "When the token expires. Absent if it has no expiry or the provider does not tell it.")
        @Nullable
        Instant expiresAt,

        @Schema(description = "When the provider last saw the token used") @Nullable
        Instant lastActiveAt) {
    public static ConnectionCheckDTO refused() {
        return new ConnectionCheckDTO(false, null, null, null, null, null, null);
    }

    /** The provider accepts the access and does not describe it. */
    public static ConnectionCheckDTO undescribed() {
        return new ConnectionCheckDTO(true, null, null, null, null, null, null);
    }

    public static ConnectionCheckDTO permitted(List<String> missing, boolean canWrite) {
        return new ConnectionCheckDTO(true, missing, canWrite, null, null, null, null);
    }
}
