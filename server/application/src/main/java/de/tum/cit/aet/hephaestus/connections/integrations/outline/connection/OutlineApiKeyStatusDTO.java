package de.tum.cit.aet.hephaestus.connections.integrations.outline.connection;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Live state of the API key behind the workspace's Outline connection, probed against Outline
 * rather than read from our own database: whether Outline still accepts it, and — when the key may
 * list itself — how Outline labels it, when it lapses and when it was last used.
 *
 * <p>Outline cannot rotate a key from a key: {@code apiKeys.create} and {@code apiKeys.delete} accept
 * only an interactive session, never a bearer token. Rotation is therefore a human act in Outline
 * followed by a re-connect here, and the value this endpoint adds is warning the admin before the
 * key lapses instead of after the mirror has gone quiet.
 */
@Schema(description = "Live state of the API key behind the workspace's Outline connection")
public record OutlineApiKeyStatusDTO(
        @NonNull
        @Schema(description = "Whether Outline still accepts the stored key. False means revoked, expired or rejected.")
        Boolean accepted,

        @Schema(
                description = "The key's name in Outline. Absent when the key cannot list itself "
                        + "(a scoped key, or one owned by a user who cannot see it) — sync is unaffected.")
        @Nullable
        String name,

        @Schema(description = "Last four characters of the key, as Outline reports them") @Nullable
        String last4,

        @Schema(description = "When the key lapses. Absent for a key created without an expiry.") @Nullable
        Instant expiresAt,

        @Schema(description = "When Outline last saw the key used") @Nullable
        Instant lastActiveAt) {}
