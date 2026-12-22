package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A connection between a workspace and an integration")
public record ConnectionSummaryDTO(
        @NonNull Long id,
        @NonNull IntegrationKind kind,
        @NonNull IntegrationFamily family,
        @NonNull IntegrationState state,
        @Nullable String displayName,
        @NonNull Instant createdAt,
        @NonNull Instant updatedAt,
        @Nullable Instant credentialsUnreadableSince,
        @Nullable Problem attentionProblem,

        @Schema(
                description =
                        "When Hephaestus erases the stored data of a connection that ended. In the past while an erasure "
                                + "must be tried again. Absent for a live connection and after the erasure")
        @Nullable
        Instant eraseAfter,

        @NonNull
        @Schema(description = "Names the state of the connection. Send it in `If-Match` to disconnect the connection")
        String etag) {
    static ConnectionSummaryDTO from(SummaryRow row) {
        return new ConnectionSummaryDTO(
                row.id(),
                row.kind(),
                row.kind().family(),
                row.state(),
                row.displayName(),
                row.createdAt(),
                row.updatedAt(),
                row.appInstallation() ? null : row.rotationFailedAt(),
                row.attentionProblem(),
                row.eraseAfter(),
                EntityTagPrecondition.format(Long.toString(row.lifecycleGeneration())));
    }

    public static ConnectionSummaryDTO from(Connection c) {
        return new ConnectionSummaryDTO(
                c.getId(),
                c.getKind(),
                c.getKind().family(),
                c.getState(),
                c.getDisplayName(),
                c.getCreatedAt(),
                c.getUpdatedAt(),
                c.credentialsUnreadableSince(),
                c.getAttentionProblem(),
                c.getEraseAfter(),
                EntityTagPrecondition.format(Long.toString(c.getLifecycleGeneration())));
    }
}
