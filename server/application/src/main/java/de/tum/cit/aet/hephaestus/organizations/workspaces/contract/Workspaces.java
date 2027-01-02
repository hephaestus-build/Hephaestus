package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface Workspaces {
    /** The stored row, never an entity that the transaction read earlier. */
    Optional<WorkspaceFacts> find(long workspaceId);

    /** Keyed by ID. An unknown ID is absent. */
    Map<Long, WorkspaceFacts> findAll(Collection<Long> workspaceIds);

    /** Each active workspace, team or personal. */
    List<WorkspaceFacts> active();

    /** Includes suspended and purged workspaces that can still have data to erase. */
    List<Long> allIds();

    /** Each workspace of the bound organization in every state, in the order of its ID. */
    List<Long> idsOfOrganization();

    Optional<Long> personalId(long accountId);
}
