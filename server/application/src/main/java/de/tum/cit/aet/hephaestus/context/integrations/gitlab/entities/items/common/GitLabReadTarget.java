package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;

public final class GitLabReadTarget {
    private GitLabReadTarget() {}

    public static GitLabCalls.Access access(GitLabCalls calls, long workspaceId) {
        Long target = WorkReadTarget.connectionId(workspaceId);
        return target == null ? calls.ofWorkspace(workspaceId) : calls.ofWorkspace(workspaceId, target);
    }
}
