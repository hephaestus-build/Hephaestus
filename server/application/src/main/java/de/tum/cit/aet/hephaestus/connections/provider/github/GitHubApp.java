package de.tum.cit.aet.hephaestus.connections.provider.github;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;

/** This server's GitHub App. Its tokens stay in Connections: {@link GitHubCalls#ofInstallation} asks with one. */
@SourceControlContract
public interface GitHubApp {

    /** Whether this server has an App and the key to sign as it. Without one, the App has no token. */
    boolean isAppConfigured();

    /** The ID of this server's App; 0 without one. */
    long appId();

    /** Whether GitHub paused the installation, as this server last heard. It asks GitHub nothing. */
    boolean isInstallationMarkedSuspended(long installationId);
}
