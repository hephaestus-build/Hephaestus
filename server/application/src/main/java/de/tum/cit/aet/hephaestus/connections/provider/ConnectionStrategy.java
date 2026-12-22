package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.Capability;
import de.tum.cit.aet.hephaestus.connections.api.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.api.SignedState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import java.net.URI;
import java.util.Set;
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

    /** Whether {@link #initiate} connects the source again that the workspace had before a disconnect. */
    default boolean reconnectsSource() {
        return false;
    }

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
                @Nullable Evidence evidence)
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
        }

        /** What an adapter verified beyond the connection. Only its own strategy reads it, when it stores the connection. */
        interface Evidence {}

        record Failed(String reason) implements ConnectFinalization {}
    }
}
