package de.tum.cit.aet.hephaestus.workspaces.spi;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Erases a closed workspace ({@link AccountWorkspaces#close}) at its erasure date. Only an owner's confirmation sets the date,
 * and a new installation on the same account clears it.
 */
public interface ClosedWorkspaceErasure {
    /** The closed workspaces whose erasure date has passed, by erasure date. */
    List<DueErasure> due(Instant now);

    /**
     * Erases a closed workspace as an owner's deletion does, if it is still due under its lock. The caller has no
     * transaction open: the removals at a provider run first, each in its own transaction.
     *
     * @return whether it erased the workspace
     */
    boolean eraseIfDue(long workspaceId, Instant now);

    /**
     * A closed workspace whose erasure date has passed.
     *
     * @param organizationId the organization that a new installation reopens the workspace for, or null if the
     *     workspace has none, as one of a personal account
     */
    record DueErasure(long workspaceId, @Nullable Long organizationId) {}
}
