package de.tum.cit.aet.hephaestus.practices.spi;

/** Group pages of reviews answer for every group of the workspace, including one hidden from the standings. */
public interface ReviewPracticeGroups {
    /** A slug of another workspace's group gives false. */
    boolean groupExists(long workspaceId, String slug);
}
