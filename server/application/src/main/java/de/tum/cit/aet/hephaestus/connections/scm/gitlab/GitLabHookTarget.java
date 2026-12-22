package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The connection as a reconcile read it before its first provider call. A registration requires the same one. */
record GitLabHookTarget(
        long workspaceId,
        long connectionId,
        long lifecycleGeneration,
        long credentialsGeneration,
        String origin,
        long groupId,
        String groupPath) {

    GitLabHookRoute route(UUID registration, UUID hook, @Nullable Long projectId) {
        return new GitLabHookRoute(
                connectionId, workspaceId, origin, groupId, groupPath, registration, hook, projectId);
    }
}
