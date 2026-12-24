package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import java.net.URI;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Per-kind connection lifecycle strategy.
 *
 * <p>Drives the user-visible "Connect X" + "Disconnect X" flows. Vendor specifics
 * (GitHub App install click vs GitLab PAT paste vs Slack OAuth)
 * live in per-kind implementations; the orchestrator stays vendor-neutral.
 */
public interface ConnectionStrategy {
    IntegrationKind kind();

    /**
     * Validate the request and return a redirect, or what the {@link TokenCheck} of the tool must confirm.
     */
    ConnectInitiation initiate(InitiateRequest request);

    /**
     * Whether {@link #initiate} can connect the source again now that the workspace had before a disconnect.
     *
     * @param appInstallation whether that connection was an installation of the provider's app, and not a credential that
     *     a person issued
     */
    default boolean reconnectsSource(boolean appInstallation) {
        return false;
    }

    /**
     * Runs in the transaction that connects the source again, after it locked the workspace.
     *
     * @param account the login or path that the provider reports for the account now
     */
    default void reconnected(long workspaceId, String account) {}

    /**
     * What a disconnect does not do at the provider, so the admin has to.
     *
     * @param appInstallation whether the connection is an installation of the provider's app, which Hephaestus asks the
     *     provider to remove, and not a credential that a person issued
     */
    Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation);

    record InitiateRequest(
            long workspaceId,
            IntegrationKind kind,
            @Nullable String serverUrl, // present for a kind whose request names a server
            @Nullable String token, // present for a kind that connects with a pasted token
            long actorAccountId // initiating admin, whom the callback checks again and the history names
            ) {
        @Override
        public String toString() {
            return "InitiateRequest[workspaceId=" + workspaceId + ", kind=" + kind + ", serverUrl=" + serverUrl
                    + ", token=***, actorAccountId=" + actorAccountId + "]";
        }
    }

    sealed interface ConnectInitiation {
        /** @param vendorUrl contains the state */
        record RedirectToVendor(URI vendorUrl, SignedState state) implements ConnectInitiation {
            @Override
            public String toString() {
                return "RedirectToVendor[vendorUrl=***, state=" + state + "]";
            }
        }

        /** The {@link TokenCheck} of the tool must confirm this before the connection is stored. */
        record CheckToken(TokenCheck.Question question) implements ConnectInitiation {}

        /**
         * The connections that ended and that the token may connect again, the newest first. The first one that the
         * {@link TokenCheck} of the tool confirms is connected.
         *
         * @param candidates at least one
         */
        record CheckDisconnected(List<Disconnected> candidates) implements ConnectInitiation {}

        /**
         * @param question asks for the account of the connection by its ID, which stays when the account is renamed. A
         *     connection that stores no ID asks for the account that the workspace follows
         */
        record Disconnected(long connectionId, TokenCheck.Question question) {}
    }

    sealed interface ConnectFinalization permits ConnectFinalization.Completed, ConnectFinalization.Failed {
        /**
         * Successful finalization. Nullable {@code config} lets strategies stamp vendor
         * metadata onto the Connection row; null keeps the config that the row has.
         */
        record Completed(
                String providerAccountId,
                @Nullable CredentialBundle credentials,
                @Nullable String displayName,
                @Nullable ConnectionConfig config,
                @Nullable Evidence evidence)
                implements ConnectFinalization {
            public Completed(
                    String providerAccountId,
                    @Nullable CredentialBundle credentials,
                    @Nullable String displayName,
                    @Nullable ConnectionConfig config) {
                this(providerAccountId, credentials, displayName, config, null);
            }

            /** 3-arg overload for strategies that don't need to upgrade the config blob. */
            public Completed(
                    String providerAccountId, @Nullable CredentialBundle credentials, @Nullable String displayName) {
                this(providerAccountId, credentials, displayName, null);
            }
        }

        /** What an adapter verified beyond the connection. Only its own strategy reads it, when it stores the connection. */
        interface Evidence {}

        /**
         * @param failure the reason that the browser gets
         * @param reason the text for a caller that accepts only JSON
         */
        record Failed(ConnectFailure failure, String reason) implements ConnectFinalization {
            /** A failure that leaves the person nothing to do but start again. */
            public Failed(String reason) {
                this(ConnectFailure.FINALIZE_FAILED, reason);
            }
        }
    }
}
