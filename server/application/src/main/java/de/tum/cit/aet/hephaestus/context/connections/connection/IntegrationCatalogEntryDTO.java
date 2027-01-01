package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool.ScopeWordsDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * One row of the integrations catalog — every kind the manifest registry knows about, joined against
 * whether (and which) Connection this workspace already has for it. Powers the overview page's
 * connect CTAs, which a bare {@code GET /connections} can't (it only returns existing rows).
 */
@Schema(description = "Integration kind availability + connection status for this workspace")
public record IntegrationCatalogEntryDTO(
        @NonNull @Schema(description = "Integration kind") IntegrationKind kind,

        @NonNull @Schema(description = "Human-readable display name")
        String displayName,

        @Nullable ScopeWordsDTO scope,

        @NonNull @Schema(description = "Whether the workspace can have more than one connection of this integration")
        Boolean severalConnections,

        @NonNull @Schema(description = "What an admin of the workspace can do next with this integration")
        IntegrationNextAction nextAction,

        @Schema(description = "Why nextAction is NONE; absent with every other action") @Nullable
        IntegrationNoActionReason noActionReason,

        @Schema(
                description =
                        "ID of the selected connection, including a disconnected one when it is the last on record")
        @Nullable
        Long connectionId,

        @Schema(description = "State of the selected connection, including DISCONNECTED after disconnect") @Nullable
        ConnectionState connectionState,

        @NonNull
        @Schema(
                description =
                        "Whether the provider manages the access of the connection that this entry names, so an admin changes it there")
        Boolean managedAtProvider,

        @NonNull
        @Schema(
                description =
                        "Whether a credential is stored for the connection that this entry names. A connection that the provider manages has none")
        Boolean credentialsStored,

        @Schema(description = "The problem that an admin acts on first; absent when nothing is wrong") @Nullable
        ConnectionProblemDTO problem,

        @Schema(
                description =
                        "What a disconnect does to the data of this connection, or what an erasure before eraseAfter does; absent when no data is stored, or this instance has the kind turned off and cannot disconnect it")
        @Nullable
        DisconnectEffectsDTO disconnectEffects,

        @Schema(
                description =
                        "When Hephaestus erases the stored data of a connection that ended. In the past while an erasure "
                                + "must be tried again. Absent for a live connection and after the erasure")
        @Nullable
        Instant eraseAfter,

        @Schema(
                description =
                        "Names the state of the connection that this entry names. Send it in `If-Match` to disconnect the connection")
        @Nullable
        String connectionEtag,

        @NonNull ProviderReference reference) {}
