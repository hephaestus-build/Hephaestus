package de.tum.cit.aet.hephaestus.practices.contract;

/** What must happen before a practice is deleted. It runs in the deleting transaction, which holds the workspace. */
public interface PracticeDeletion {
    void beforePracticeDeletion(long workspaceId, long practiceId);
}
