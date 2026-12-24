package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Collection;
import java.util.Map;

/** The source of many workspaces in one read, for a list of them. Connections implements it. */
public interface WorkspaceSourceKinds {
    /**
     * {@link WorkspaceSourceConnection#activeKind} of each of these workspaces, by workspace ID. A workspace without
     * one is absent.
     *
     * @throws IllegalStateException when one of them has more than one active source connection
     */
    Map<Long, IntegrationKind> activeKinds(Collection<Long> workspaceIds);
}
