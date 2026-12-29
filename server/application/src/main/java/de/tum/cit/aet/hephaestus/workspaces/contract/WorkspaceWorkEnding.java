package de.tum.cit.aet.hephaestus.workspaces.contract;

/**
 * Ends the work of a closed workspace that nothing else ends, at the workspace's erasure date. The erasure waits for
 * that work ({@link WorkspacePurgeGuard}), and a closed workspace starts none of it.
 */
public interface WorkspaceWorkEnding {
    /**
     * Asks for the end of the work, in the caller's transaction, which holds the workspace row. The work ends after the
     * commit, so the purge guards can still refuse until then.
     */
    void endWork(long workspaceId);
}
