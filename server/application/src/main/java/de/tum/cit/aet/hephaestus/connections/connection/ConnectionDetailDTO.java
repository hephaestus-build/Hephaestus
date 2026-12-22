package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Names each fact it serves. The stored configuration never crosses the API: it holds routes and fingerprints. */
@Schema(description = "A connection, with what is known about its token and its webhook")
public record ConnectionDetailDTO(
        @NonNull Long id,
        @NonNull IntegrationKind kind,
        @NonNull IntegrationFamily family,
        @NonNull IntegrationState state,
        @Nullable String displayName,
        @NonNull Instant createdAt,
        @NonNull Instant updatedAt,
        @Nullable Instant credentialsUnreadableSince,
        @Nullable LocalDate tokenExpiresAt,
        @Nullable Instant tokenExpiryCheckedAt,
        ConnectionConfig.@Nullable WebhookFailure webhookFailure,
        @Nullable Problem attentionProblem,

        @NonNull
        @Schema(description = "Names the state of the connection. Send it in `If-Match` to disconnect the connection")
        String etag) {
    public static ConnectionDetailDTO from(Connection c) {
        var gitlab = c.getConfig() instanceof ConnectionConfig.GitLabConfig config ? config : null;
        var tokenMetadata = gitlab == null ? null : gitlab.tokenMetadata();
        return new ConnectionDetailDTO(
                c.getId(),
                c.getKind(),
                c.getKind().family(),
                c.getState(),
                c.getDisplayName(),
                c.getCreatedAt(),
                c.getUpdatedAt(),
                c.credentialsUnreadableSince(),
                tokenMetadata == null ? null : tokenMetadata.expiresAt(),
                tokenMetadata == null ? null : tokenMetadata.checkedAt(),
                gitlab == null ? null : gitlab.webhookFailure(),
                c.getAttentionProblem(),
                EntityTagPrecondition.format(Long.toString(c.getLifecycleGeneration())));
    }
}
