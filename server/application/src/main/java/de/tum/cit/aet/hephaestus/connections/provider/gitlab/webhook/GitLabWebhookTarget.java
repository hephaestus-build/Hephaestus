package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup.Binding;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the webhooks of a GitLab connection are named after, and the group that they serve.
 *
 * @param groupPath only a webhook of a 1.0 release candidate is named after it. Remove this with the rc-to-1.0 cutover
 *                  code (#4559).
 */
record GitLabWebhookTarget(long workspaceId, long connectionId, String origin, long groupId, String groupPath) {

    /** Empty for a connection without a usable server address or a group path. */
    static Optional<GitLabWebhookTarget> of(Binding binding) {
        String path = binding.accountLogin();
        if (path == null || path.isBlank() || !(binding.config() instanceof GitLabConfig config)) {
            return Optional.empty();
        }
        return ScmOrigin.of(config.serverUrl())
                .map(origin -> new GitLabWebhookTarget(
                        binding.ref().workspaceId(),
                        binding.ref().connectionId(),
                        origin,
                        config.gitlabGroupId(),
                        path));
    }

    GitLabWebhookRoute route(UUID registration, UUID hook, @Nullable Long projectId) {
        return new GitLabWebhookRoute(connectionId, workspaceId, origin, groupId, registration, hook, projectId);
    }
}
