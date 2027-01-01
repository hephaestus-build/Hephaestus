package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectFinalization.Completed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectFinalization.Evidence;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;

/** An installation as GitHub described it to the app itself, not to the person. */
public record VerifiedInstallation(InstallationData data) implements Evidence {

    /** The connection to this installation of the GitHub App {@code appId}. It has no credential. */
    public Completed completed(long appId) {
        return new Completed(
                Long.toString(data.installationId()),
                null,
                data.accountLogin(),
                new GitHubAppConfig(data.installationId(), appId, null),
                this);
    }
}
