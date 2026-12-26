package de.tum.cit.aet.hephaestus.practices.contract;

/** What must go before Practices can delete a draft: Reviews has the trials, and nothing else refers to a draft. */
public interface DraftErasure {
    /** Deletes every trial of the practice, in the caller's transaction. */
    void deleteAll(long workspaceId, long practiceId);
}
