package de.tum.cit.aet.hephaestus.agentruns.run;

import org.springframework.modulith.NamedInterface;

/** Whose authority a server-held run carries ({@link AgentRuns#enqueueServer}). */
@NamedInterface(name = "runs", propagate = false)
public sealed interface RunScope permits RunScope.Workspace, RunScope.Account {

    /** Work of a workspace. Its run carries the workspace's generation as the enqueue reads it. */
    @NamedInterface(name = "runs", propagate = false)
    record Workspace(long workspaceId) implements RunScope {
        public Workspace {
            if (workspaceId <= 0) throw new IllegalArgumentException("A workspace run names its workspace");
        }
    }

    /**
     * A person's work outside any workspace. Its run has no workspace and carries the account generation that the
     * owner's admission read. The run does not store the account: the owner names it ({@link AgentRunHandler#account}).
     */
    @NamedInterface(name = "runs", propagate = false)
    record Account(long accountId, long accountGeneration) implements RunScope {
        public Account {
            if (accountId <= 0) throw new IllegalArgumentException("An account run names its account");
            if (accountGeneration < 0) throw new IllegalArgumentException("A generation counts from 0");
        }
    }
}
