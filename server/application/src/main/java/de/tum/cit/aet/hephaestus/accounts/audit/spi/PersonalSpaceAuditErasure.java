package de.tum.cit.aet.hephaestus.accounts.audit.spi;

public interface PersonalSpaceAuditErasure {
    /**
     * Deletes the trail of a personal space that its owner's erasure ends, in the caller's transaction. The space had
     * one member, so its trail is that person's alone. The database refuses this for any other workspace: a team's
     * rows go only after the retention window.
     */
    void erasePersonalSpaceTrail(long workspaceId);
}
