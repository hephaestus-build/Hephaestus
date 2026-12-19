package de.tum.cit.aet.hephaestus.workspaces.project.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * The submitted versions that the decisions of a team cite (ADR 0165). The module that stores submitted work implements
 * it, so the decisions do not depend on that module. An end is permanent: a version that has ended never becomes
 * available again.
 */
public interface CitedTeamVersions {
    /**
     * Whether a writer may cite {@code version} now, with its row share-locked until the caller's transaction ends. A
     * withdrawal, an erasure or a removal beside it waits for that end, or committed before and is read here. Only an
     * expiry date passes without a write. Requires a transaction.
     */
    boolean holdAvailable(long workspaceId, Ref version);

    /** The team item of each of {@code versionIds} that the workspace stores, in any state. */
    Map<UUID, Long> itemsOf(long workspaceId, Collection<UUID> versionIds);

    /** A submitted version of a team item. */
    record Ref(long teamItemId, UUID versionId) {}
}
