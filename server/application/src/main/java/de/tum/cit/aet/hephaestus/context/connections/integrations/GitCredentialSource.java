package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.egress.provider.SourceControlContract;
import org.springframework.modulith.NamedInterface;

/** What Git needs from each provider with repositories: the credential of a workspace's connection, and the ref of a review. */
@SourceControlContract
@NamedInterface(name = "integrations", propagate = false)
public interface GitCredentialSource {
    IntegrationKind kind();

    /**
     * One read of the connection gives the credential and its server, so a connection that moved after the caller built
     * the clone URL gives no access. It can call the provider, so call it with no transaction.
     */
    GitAccess find(long workspaceId, long connectionId, String cloneUrl);

    /** A sync must know if the provider refuses the whole connection, even during a Git fetch. */
    default GitAccess findForSync(long workspaceId, long connectionId, String cloneUrl) {
        return find(workspaceId, connectionId, cloneUrl);
    }

    /** The ref of the target repository that shows the head of a review, also for a contribution from a fork. */
    String reviewHead(long number);
}
