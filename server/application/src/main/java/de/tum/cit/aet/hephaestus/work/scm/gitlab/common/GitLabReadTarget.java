package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;

public final class GitLabReadTarget {
    private GitLabReadTarget() {}

    public static GitLabCalls.Access access(GitLabCalls calls, long workspaceId) {
        Long target = WorkReadTarget.connectionId(workspaceId);
        return target == null ? calls.ofWorkspace(workspaceId) : calls.ofWorkspace(workspaceId, target);
    }
}
