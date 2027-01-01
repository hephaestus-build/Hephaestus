package de.tum.cit.aet.hephaestus.ai.runtime;

import java.util.UUID;

/** A change of model, budget or workspace state can let a waiting session continue. */
public interface SessionWaits {
    record Changed(long workspaceId) {}

    /** A budget shared by the workspaces of an organization changed. */
    record BudgetChanged(long organizationId) {}

    void register(long workspace, String address, UUID id);

    void clear(long workspace, String address, UUID id);
}
