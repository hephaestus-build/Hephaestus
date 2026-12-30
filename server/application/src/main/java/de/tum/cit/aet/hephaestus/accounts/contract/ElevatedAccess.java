package de.tum.cit.aet.hephaestus.accounts.contract;

/**
 * Workspaces implements this check. Both audit ledgers ask it when they write an entry, so a producer
 * can neither forget the flag nor claim one it did not earn.
 */
public interface ElevatedAccess {
    /** Whether the current request reached this exact workspace on instance-admin authority. */
    boolean reached(long workspaceId);
}
