package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import java.util.List;
import java.util.Optional;

/** The credential with which an adapter removes a resource, also for a connection that ended. */
public interface RemovalCredentials {
    /**
     * The credential that may remove {@code target}, from the first of {@code owners} that has one. An owner can have
     * ended, and it keeps its credential for this for a limited time. The settings and the credential come from one
     * read, so a credential never goes to an address that it does not belong to.
     */
    Optional<CredentialBundle> removalCredential(ProviderResource target, List<WorkspaceConnectionRef> owners);
}
