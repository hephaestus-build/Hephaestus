package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.Capability;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.SignedState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Per-kind connection lifecycle strategy.
 *
 * <p>Drives the user-visible "Connect X" + "Disconnect X" flows. Vendor specifics
 * (GitHub App install click vs GitLab PAT paste vs Slack OAuth)
 * live in per-kind implementations; the orchestrator stays vendor-neutral.
 */
public interface ConnectionStrategy extends CapabilityImplementation {
    @Override
    default Capability capability() {
        return Capability.CONNECT;
    }

    /**
     * Validate the request and return a redirect or the result of an inline credential check.
     */
    ConnectInitiation initiate(InitiateRequest request);

    /**
     * Complete a redirect-style flow: the vendor sent the user back via
     * callback with code/state/etc.
     */
    ConnectFinalization finalizeConnect(IntegrationRef ref, Map<String, String> callbackParams);

    /**
     * Holds the provider instance of a verified callback, so that the provider's own event on it waits for the result.
     * Joins the transaction that completes the connection, after the copy fence and before any workspace or connection
     * row.
     */
    default void holdForCompletion(IntegrationRef target) {}

    /** Updates the adapter's own records in the same transaction, after the connection is active. */
    default void afterCompletion(IntegrationRef target) {}

    /**
     * Where a callback carrying no state goes when it is the provider ending a flow started on its own site rather
     * than from a workspace: a path in the application, such as {@code /} for home. It connects nothing, so the
     * callback sends the person there instead of reporting a failure. Empty when the callback is not one.
     */
    default Optional<String> providerInitiatedLanding(Map<String, String> callbackParams) {
        return Optional.empty();
    }

    /**
     * Erases the data this integration mirrored into the workspace. Joins the caller's transaction and
     * throws on failure, so a disconnect that cannot erase leaves the connection as it was. Idempotent.
     */
    void eraseLocalData(IntegrationRef ref);

    /**
     * Erases the data as {@link #eraseLocalData} does, inside a workspace purge. The purge holds the workspace row
     * exclusively and deletes the workspace's conversations itself. So an integration that tells the conversations of
     * an erasure tells them nothing here: their listener would take the context fence after that row ({@code
     * docs/contributor/transactions.mdx} § Lock in one order).
     */
    default void eraseLocalDataForPurge(IntegrationRef ref) {
        eraseLocalData(ref);
    }

    record InitiateRequest(
            long workspaceId,
            IntegrationKind kind,
            @Nullable String serverUrl, // present for a kind whose request names a server
            @Nullable String token, // present for a kind that connects with a pasted token
            @Nullable Long actorAccountId // initiating admin, woven into the OAuth state so the audit row attributes it
            ) {}

    sealed interface ConnectInitiation {
        record RedirectToVendor(URI vendorUrl, SignedState state) implements ConnectInitiation {}

        sealed interface Inline extends ConnectInitiation {
            CredentialBundle credentials();

            String instanceKey();
        }

        /** The adapter supplies the configuration it verified, including on a reinstall. */
        record Install(CredentialBundle credentials, String instanceKey, ConnectionConfig config) implements Inline {}

        /**
         * Reuse the disconnected source and its scope. Its settings are read in the transaction that connects it, so a
         * change after the credential check is kept.
         */
        record ReconnectSource(CredentialBundle credentials, String instanceKey) implements Inline {}
    }

    sealed interface ConnectFinalization permits ConnectFinalization.Completed, ConnectFinalization.Failed {
        /**
         * Successful finalization. Nullable {@code config} lets strategies stamp vendor
         * metadata onto the Connection row; null keeps the placeholder set by
         * {@code findOrCreatePendingConnection}.
         */
        record Completed(
                String instanceKey,
                @Nullable CredentialBundle credentials,
                @Nullable String displayName,
                @Nullable ConnectionConfig config,
                @Nullable UUID exchangeAttemptId)
                implements ConnectFinalization {
            public Completed(
                    String instanceKey,
                    @Nullable CredentialBundle credentials,
                    @Nullable String displayName,
                    @Nullable ConnectionConfig config) {
                this(instanceKey, credentials, displayName, config, null);
            }

            /** 3-arg overload for strategies that don't need to upgrade the config blob. */
            public Completed(String instanceKey, @Nullable CredentialBundle credentials, @Nullable String displayName) {
                this(instanceKey, credentials, displayName, null);
            }

            /** An installation of the GitHub App {@code appId} on the account {@code login}. It has no credential. */
            public static Completed ofGitHubInstallation(long installationId, long appId, String login) {
                return new Completed(
                        Long.toString(installationId),
                        null,
                        login,
                        new ConnectionConfig.GitHubAppConfig(installationId, appId, login, null, Set.of()));
            }
        }

        record Failed(String reason) implements ConnectFinalization {}
    }
}
