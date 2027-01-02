package de.tum.cit.aet.hephaestus.reviews.disputes.contract;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What one person says against Findings that they can read. A Dispute is about the Finding, so a later version of it
 * keeps the Dispute. Everyone who can read the review sees who said it and why, and the form says so before.
 */
public interface FindingDisputes {
    /** @param at when the person said it */
    record Said(Instant at, @Nullable String reason) {}

    /**
     * Opens a Dispute about the Finding of this version, or does nothing while the person already has an open one. The
     * caller proves that this person reads the Finding. If it holds a lock, it took the fence for a copy and the account
     * before.
     */
    void open(long workspaceId, long accountId, UUID findingVersion, @Nullable String reason);

    /** Takes back what this person said against the Finding, as far as no admin decided about it. */
    void takeBack(long workspaceId, long accountId, UUID findingVersion);

    /** The open Disputes of this person, by the version that the caller asked about. */
    Map<UUID, Said> of(long workspaceId, long accountId, Collection<UUID> findingVersions);
}
