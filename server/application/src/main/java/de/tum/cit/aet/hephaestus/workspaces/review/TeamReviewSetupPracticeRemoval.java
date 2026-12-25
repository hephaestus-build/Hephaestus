package de.tum.cit.aet.hephaestus.workspaces.review;

/** Takes a practice out of the standing team setups before it is deleted. The caller holds the workspace. */
public interface TeamReviewSetupPracticeRemoval {
    void beforePracticeDeletion(long workspaceId, long practiceId);
}
