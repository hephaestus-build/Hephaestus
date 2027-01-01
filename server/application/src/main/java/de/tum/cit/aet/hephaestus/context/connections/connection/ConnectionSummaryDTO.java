package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A connection that just became active")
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
        String etag,

        @NonNull ProviderReference reference) {
    static ProviderReference reference(
            long id, ConnectionConfig config, @Nullable String title, ConnectionState state) {
        var server = config.sourceAccess()
                .map(ConnectionConfig.SourceAccess::serverUrl)
                .or(() -> config.accountLink().map(ConnectionConfig.AccountLink::serverUrl))
                .orElse(null);
        return ProviderReference.Origin.connection(id, config.kind(), server)
                .tool(title, state == ConnectionState.DISCONNECTED);
    }

    /** Only for an administrator with current, separate proof of access to the named root. */
    static ProviderReference adminReference(
            long id,
            ConnectionConfig config,
            @Nullable String title,
            ConnectionState state,
            long nativeId,
            AccountType type,
            String path,
            @Nullable String managementUrl) {
        if (state != ConnectionState.ACTIVE) return reference(id, config, title, state);
        var origin = ProviderReference.Origin.connection(id, config.kind(), config.configuredUrl());
        var place =
                origin.host() == null ? ProviderReference.UNAVAILABLE : config.rootPlace(origin, nativeId, type, path);
        var url = place instanceof ProviderReference.VisiblePlace
                ? config.managementUrl(type, path, managementUrl)
                : null;
        return origin.tool(title, false, place, url);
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
                EntityTagPrecondition.format(EndingTokens.disconnectTag(c.getLifecycleGeneration(), false)),
                reference(c.getId(), c.getConfig(), c.getDisplayName(), c.getState()));
    }
}
