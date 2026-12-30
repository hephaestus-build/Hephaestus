package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import java.util.List;

/** Source selectors that need a workspace-scoped grant, independent of the current activity page. */
public interface WorkSources {
    List<ProviderReference.Origin> forMember(long workspaceId, long accountId);
}
