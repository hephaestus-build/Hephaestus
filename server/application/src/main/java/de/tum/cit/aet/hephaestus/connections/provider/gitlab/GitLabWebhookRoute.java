package de.tum.cit.aet.hephaestus.connections.provider.gitlab;

import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Webhook;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSecretToken;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * What a verified {@link GitLabWebhookSecretToken} proves about the webhook that sent it. It holds the claims, not the token.
 *
 * @param registration the registration that created the webhook
 * @param hook         the webhook's own id at Hephaestus, chosen before GitLab created it
 * @param projectId    the project of a project webhook, or {@code null} for the group webhook
 */
public record GitLabWebhookRoute(
        long connectionId,
        long workspaceId,
        String providerOrigin,
        long groupId,
        UUID registration,
        UUID hook,
        @Nullable Long projectId) {

    /** Stored events carry this text, so it must not change. */
    private static final String SUBJECT_PREFIX = "gitlab.?connection.";

    /** The subject of an event that a webhook of the connection delivered. */
    public static String subject(long connectionId, String event) {
        return SUBJECT_PREFIX + connectionId + "." + event;
    }

    /** Whether {@code subject} has the form of {@link #subject}, so that it names a connection. */
    public static boolean owns(String subject) {
        return subject.startsWith(SUBJECT_PREFIX);
    }

    public Webhook sender() {
        return new Webhook(providerOrigin, workspaceId, connectionId, groupId, registration, hook, projectId);
    }

    /**
     * Whether this webhook can have sent {@code payload}. A project webhook sends only its own project, so each project
     * id in the payload must be that one. A group webhook sends every project of its group.
     */
    public boolean covers(JsonNode payload) {
        if (projectId == null) return true;
        var named = Stream.of(payload.path("project").path("id"), payload.path("project_id"))
                .filter(id -> !id.isMissingNode() && !id.isNull())
                .toList();
        return !named.isEmpty()
                && named.stream()
                        .allMatch(id -> id.isIntegralNumber() && id.canConvertToLong() && id.asLong() == projectId);
    }

    /** The connection, its workspace and the group. The group has its ID here and no path, because a path can change. */
    public String owner() {
        return String.join(
                "\n", Long.toString(connectionId), Long.toString(workspaceId), providerOrigin, Long.toString(groupId));
    }

    public String canonical() {
        return String.join(
                "\n",
                owner(),
                registration.toString(),
                hook.toString(),
                projectId == null ? "" : Long.toString(projectId));
    }

    /** {@link UUID#fromString} also reads shortened forms. Only the form that Hephaestus writes names an id. */
    public static UUID canonicalId(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw new IllegalArgumentException("Not a canonical id");
        return id;
    }
}
