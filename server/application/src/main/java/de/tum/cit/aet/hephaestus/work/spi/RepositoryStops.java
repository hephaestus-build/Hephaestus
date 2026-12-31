package de.tum.cit.aet.hephaestus.work.spi;

/** A module forgets here what an admin chose for a repository only while the workspace reads it. */
public interface RepositoryStops {
    /**
     * No connection of the workspace reads the repository any more. Work calls this in the transaction of the change,
     * also for a stopped GitLab project, whose item stays. The repository can come back later.
     */
    void stopped(long workspaceId, long repositoryItemId);
}
