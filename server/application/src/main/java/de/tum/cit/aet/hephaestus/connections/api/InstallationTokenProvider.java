package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
/**
 * The access of this server's App to its installations. An event can name an installation without a workspace, so the
 * App is asked by installation, not by workspace.
 */
@SourceControlContract
public interface InstallationTokenProvider {

    /** Whether this server has an App and the key to sign as it. Without one, the App has no token. */
    boolean isAppConfigured();

    /** The ID of this server's App; 0 without one. */
    long appId();

    /**
     * A valid access token of an installation. It is cached, so ask again for each use.
     *
     * @throws InstallationNotFoundException if the installation is gone
     * @throws InstallationSuspendedException if the provider paused the installation
     */
    String installationToken(long installationId);
}
