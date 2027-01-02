package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.SummaryRow;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Names each fact it serves. The stored configuration never crosses the API: it holds routes and fingerprints. */
@Schema(description = "A connection, how far Hephaestus has read it, what is wrong with it and what an admin can do")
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

        @NonNull @Schema(description = "What an admin of the workspace can do next with this connection")
        IntegrationNextAction nextAction,

        @Schema(description = "Why nextAction is NONE; absent with every other action") @Nullable
        IntegrationNoActionReason noActionReason,

        @NonNull
        @Schema(
                description =
                        "Whether the provider manages the access of this connection, so an admin changes it there")
        Boolean managedAtProvider,

        @NonNull
        @Schema(
                description =
                        "Whether a credential is stored for this connection. A connection that the provider manages has none")
        Boolean credentialsStored,

        @Schema(description = "The problem that an admin acts on first; absent when nothing is wrong") @Nullable
        ConnectionProblemDTO problem,

        @Schema(
                description =
                        "What a disconnect does to the data of this connection, or what an erasure before eraseAfter does; "
                                + "absent when no data is stored, or this instance cannot disconnect it")
        @Nullable
        DisconnectEffectsDTO disconnectEffects,

        @Schema(
                description =
                        "When Hephaestus erases the stored data of a connection that ended. In the past while an erasure "
                                + "must be tried again. Absent for a live connection and after the erasure")
        @Nullable
        Instant eraseAfter,

        @NonNull
        @Schema(description = "Names the state of the connection. Send it in `If-Match` to disconnect the connection")
        String etag,

        @Nullable
        @Schema(
                description =
                        "Since when an admin holds the connection. Hephaestus then reads and reviews nothing and posts nothing new "
                                + "through it, but can take back its own comments and reactions; absent while it is not paused")
        ConnectionPauseDTO pause,

        @Nullable
        @Schema(description = "How far Hephaestus has read this connection; absent unless the connection is active")
        ConnectionProgressDTO progress,

        @Nullable
        @Schema(
                description =
                        "Whether people from this connection can join the workspace; absent unless it is an active connection to a code host")
        Boolean membersJoin,

        @NonNull ProviderReference reference) {
    static ConnectionDetailDTO from(
            SummaryRow row,
            IntegrationNextAction nextAction,
            @Nullable IntegrationNoActionReason noActionReason,
            boolean credentialsStored,
            @Nullable ConnectionProblemDTO problem,
            @Nullable DisconnectEffectsDTO disconnectEffects,
            String etag,
            @Nullable ConnectionPauseDTO pause,
            @Nullable ConnectionProgressDTO progress,
            @Nullable Boolean membersJoin) {
        var token = row.config().tokenMetadata();
        return new ConnectionDetailDTO(
                row.id(),
                row.kind(),
                row.kind().family(),
                row.state(),
                row.displayName(),
                row.createdAt(),
                row.updatedAt(),
                token == null ? null : token.expiresAt(),
                token == null ? null : token.checkedAt(),
                nextAction,
                noActionReason,
                row.managedAtProvider(),
                credentialsStored,
                problem,
                disconnectEffects,
                row.eraseAfter(),
                etag,
                pause,
                progress,
                membersJoin,
                ConnectionSummaryDTO.reference(row.id(), row.config(), row.displayName(), row.state()));
    }
}
