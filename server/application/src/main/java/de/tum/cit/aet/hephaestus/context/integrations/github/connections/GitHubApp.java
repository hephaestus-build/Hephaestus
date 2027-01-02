package de.tum.cit.aet.hephaestus.context.integrations.github.connections;

import de.tum.cit.aet.hephaestus.context.connections.contract.SourceControlContract;

/** This server's GitHub App. Its tokens stay in Connections: {@link GitHubCalls#ofInstallation} asks with one. */
@SourceControlContract
public interface GitHubApp {

    /** Whether this server has an App and the key to sign as it. Without one, the App has no token. */
    boolean isAppConfigured();

    /** The ID of this server's App; 0 without one. */
    long appId();

    /** Check the installation itself. An owner may still need to approve a change to the App. */
    Permissions permissions(long installationId);

    record Permissions(boolean discussions, boolean projects, boolean organization) {}
}
