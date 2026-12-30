package de.tum.cit.aet.hephaestus.work.scm.github.common;

import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;

public final class GitHubReadTarget {
    private GitHubReadTarget() {}

    public static GitHubCalls.Access access(GitHubCalls calls, long workspaceId) {
        Long target = WorkReadTarget.connectionId(workspaceId);
        return target == null ? calls.ofWorkspace(workspaceId) : calls.ofWorkspace(workspaceId, target);
    }
}
