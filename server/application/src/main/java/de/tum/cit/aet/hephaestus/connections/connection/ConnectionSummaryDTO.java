package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A connection between a workspace and an integration")
public record ConnectionSummaryDTO(
        @NonNull Long id,
        @NonNull IntegrationKind kind,
        @NonNull IntegrationFamily family,
        @NonNull ConnectionState state,
        @Nullable String displayName,
        @NonNull Instant createdAt,
        @NonNull Instant updatedAt,

        @Schema(description = "The problem that an admin acts on first; absent when nothing is wrong") @Nullable
        ConnectionProblemDTO problem,

        @Schema(
                description =
                        "When Hephaestus erases the stored data of a connection that ended. In the past while an erasure "
                                + "must be tried again. Absent for a live connection and after the erasure")
        @Nullable
        Instant eraseAfter,

        @NonNull
        @Schema(description = "Names the state of the connection. Send it in `If-Match` to disconnect the connection")
        String etag) {
    static ConnectionSummaryDTO from(SummaryRow row, boolean tokenEnds, @Nullable ConnectionProblemDTO problem) {
        return new ConnectionSummaryDTO(
                row.id(),
                row.kind(),
                row.kind().family(),
                row.state(),
                row.displayName(),
                row.createdAt(),
                row.updatedAt(),
                problem,
                row.eraseAfter(),
                EntityTagPrecondition.format(EndingTokens.disconnectTag(row.lifecycleGeneration(), tokenEnds)));
    }

    /**
     * A connection that just became active: no earlier report about it is left, and nobody looked at its token yet, so
     * its disconnect does not end the token.
     */
    public static ConnectionSummaryDTO from(Connection c) {
        return new ConnectionSummaryDTO(
                c.getId(),
                c.getKind(),
                c.getKind().family(),
                c.getState(),
                c.getDisplayName(),
                c.getCreatedAt(),
                c.getUpdatedAt(),
                ConnectionProblemDTO.from(c.getKind(), c.problem(), List.of(), false),
                c.getEraseAfter(),
                EntityTagPrecondition.format(EndingTokens.disconnectTag(c.getLifecycleGeneration(), false)));
    }
}
