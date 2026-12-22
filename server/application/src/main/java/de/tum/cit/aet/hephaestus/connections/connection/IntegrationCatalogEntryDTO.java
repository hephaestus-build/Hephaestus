package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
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

        @NonNull @Schema(description = "Whether this workspace has a (non-UNINSTALLED) connection for this kind")
        Boolean connected,

        @NonNull
        @Schema(
                description =
                        "Whether this deployment can connect this kind. False when the operator has not enabled it, so a connect request cannot succeed")
        Boolean connectable,

        @Schema(
                description =
                        "ID of the selected connection, including a disconnected one when it is the last on record")
        @Nullable
        Long connectionId,

        @Schema(description = "State of the selected connection, including UNINSTALLED after disconnect") @Nullable
        IntegrationState connectionState,

        @NonNull
        @Schema(
                description =
                        "Whether the connection that this entry names is an installation of the GitHub App, which GitHub manages")
        Boolean appInstallation,

        @NonNull
        @Schema(
                description =
                        "Whether a credential is stored for the connection that this entry names. An installation of the GitHub App has none")
        Boolean credentialsStored,

        @Schema(
                description =
                        "When the stored credential was first found unreadable with the server's keys; absent while it reads")
        @Nullable
        Instant credentialsUnreadableSince,

        @Schema(description = "A problem with the connection that an admin should act on; absent while there is none")
        @Nullable
        Problem attentionProblem,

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
        String connectionEtag) {}
