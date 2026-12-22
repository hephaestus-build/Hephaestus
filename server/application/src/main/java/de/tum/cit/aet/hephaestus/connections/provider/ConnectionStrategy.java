package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.Capability;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.SignedState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.InstallationData;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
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
    ConnectFinalization finalizeConnect(ConnectionTarget target, Map<String, String> callbackParams);

    /**
     * Stores the connection of a verified callback, in the transaction that completes it. The caller holds the copy
     * fence and no workspace or connection row. An adapter whose provider also reports the instance takes its locks and
     * writes its own records around {@code connection}.
     *
     * @param connection stores and activates the connection
     */
    default <T> T complete(long workspaceId, ConnectFinalization.Completed verified, Supplier<T> connection) {
        return connection.get();
    }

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
            long actorAccountId // initiating admin, whom the callback checks again and the history names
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
         * metadata onto the Connection row; null keeps the config that the row has.
         */
        record Completed(
                String instanceKey,
                @Nullable CredentialBundle credentials,
                @Nullable String displayName,
                @Nullable ConnectionConfig config,
                @Nullable UUID exchangeAttemptId,
                @Nullable VerifiedInstallation installation)
                implements ConnectFinalization {
            public Completed(
                    String instanceKey,
                    @Nullable CredentialBundle credentials,
                    @Nullable String displayName,
                    @Nullable ConnectionConfig config,
                    @Nullable UUID exchangeAttemptId) {
                this(instanceKey, credentials, displayName, config, exchangeAttemptId, null);
            }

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

            /** An installation of the GitHub App {@code appId}. It has no credential. */
            public static Completed ofGitHubInstallation(long appId, VerifiedInstallation installation) {
                InstallationData data = installation.data();
                return new Completed(
                        Long.toString(data.installationId()),
                        null,
                        data.accountLogin(),
                        new ConnectionConfig.GitHubAppConfig(
                                data.installationId(), appId, data.accountLogin(), null, Set.of()),
                        null,
                        installation);
            }
        }

        /** An installation as the provider described it to the app itself, not to the person. */
        record VerifiedInstallation(InstallationData data, RepositorySelection repositorySelection) {}

        record Failed(String reason) implements ConnectFinalization {}
    }
}
