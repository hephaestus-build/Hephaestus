package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import java.util.List;

/** What the connections know about an access token that a person made and whose revocation is open. */
public interface PastedTokenHolders {
    /** Whether one of {@code owners} still stores the token. Without it, only a person can revoke the token. */
    boolean isStored(ProviderResource token, List<WorkspaceConnectionRef> owners);

    /** Whether a connection besides {@code owners} needs the token, or can need it because the two cannot be compared. */
    boolean isNeededElsewhere(ProviderResource token, List<WorkspaceConnectionRef> owners);
}
