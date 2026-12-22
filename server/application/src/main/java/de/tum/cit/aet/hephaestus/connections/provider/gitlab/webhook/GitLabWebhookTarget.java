package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The connection as a reconcile read it before its first provider call. A registration requires the same one. */
record GitLabWebhookTarget(
        long workspaceId,
        long connectionId,
        long lifecycleGeneration,
        long credentialsGeneration,
        String origin,
        long groupId,
        String groupPath) {

    GitLabWebhookRoute route(UUID registration, UUID hook, @Nullable Long projectId) {
        return new GitLabWebhookRoute(
                connectionId, workspaceId, origin, groupId, groupPath, registration, hook, projectId);
    }
}
