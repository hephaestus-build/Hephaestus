package de.tum.cit.aet.hephaestus.ai.providers.runtime;

import java.util.UUID;

/** A change of model, budget or workspace state can let a waiting session continue. */
public interface SessionWaits {
    record Changed(long workspaceId) {}

    /** The installation budget changed. */
    record BudgetChanged() {}

    /** @param budget whether a used budget is the cause. Then the session goes on by itself in the next month */
    void register(long workspace, String address, UUID id, boolean budget);

    void clear(long workspace, String address, UUID id);
}
