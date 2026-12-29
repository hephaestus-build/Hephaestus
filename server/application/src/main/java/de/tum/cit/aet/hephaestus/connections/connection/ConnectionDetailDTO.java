package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Names each fact it serves. The stored configuration never crosses the API: it holds routes and fingerprints. */
@Schema(description = "A connection, with what is known about its token and what is wrong with it")
public record ConnectionDetailDTO(
        @NonNull Long id,
        @NonNull IntegrationKind kind,
        @NonNull IntegrationFamily family,
        @NonNull ConnectionState state,
        @Nullable String displayName,
        @NonNull Instant createdAt,
        @NonNull Instant updatedAt,
        @Nullable LocalDate tokenExpiresAt,
        @Nullable Instant tokenExpiryCheckedAt,

        @Schema(description = "The problem that an admin acts on first; absent when nothing is wrong") @Nullable
        ConnectionProblemDTO problem,

        @NonNull
        @Schema(description = "Names the state of the connection. Send it in `If-Match` to disconnect the connection")
        String etag,

        @NonNull ProviderReference reference) {
    static ConnectionDetailDTO from(Connection c, boolean tokenEnds, @Nullable ConnectionProblemDTO problem) {
        var tokenMetadata = c.getConfig().tokenMetadata();
        return new ConnectionDetailDTO(
                c.getId(),
                c.getKind(),
                c.getKind().family(),
                c.getState(),
                c.getDisplayName(),
                c.getCreatedAt(),
                c.getUpdatedAt(),
                tokenMetadata == null ? null : tokenMetadata.expiresAt(),
                tokenMetadata == null ? null : tokenMetadata.checkedAt(),
                problem,
                EntityTagPrecondition.format(EndingTokens.disconnectTag(c.getLifecycleGeneration(), tokenEnds)),
                ConnectionSummaryDTO.reference(c.getId(), c.getConfig(), c.getDisplayName(), c.getState()));
    }
}
