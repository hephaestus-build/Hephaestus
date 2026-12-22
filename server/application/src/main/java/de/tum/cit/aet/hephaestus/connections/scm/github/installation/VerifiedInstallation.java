package de.tum.cit.aet.hephaestus.connections.scm.github.installation;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization.Completed;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization.Evidence;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.InstallationData;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import java.util.Set;

/** An installation as GitHub described it to the app itself, not to the person. */
public record VerifiedInstallation(InstallationData data, RepositorySelection repositorySelection) implements Evidence {

    /** The connection to this installation of the GitHub App {@code appId}. It has no credential. */
    public Completed completed(long appId) {
        return new Completed(
                Long.toString(data.installationId()),
                null,
                data.accountLogin(),
                new GitHubAppConfig(data.installationId(), appId, data.accountLogin(), null, Set.of()),
                null,
                this);
    }
}
