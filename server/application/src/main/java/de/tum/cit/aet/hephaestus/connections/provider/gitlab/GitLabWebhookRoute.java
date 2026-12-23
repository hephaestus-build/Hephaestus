package de.tum.cit.aet.hephaestus.connections.provider.gitlab;

import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Webhook;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSecretToken;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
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
        String groupPath,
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

    /** The headers a delivery verified for this route is published with. */
    public Map<String, String> headers() {
        var headers = new LinkedHashMap<String, String>();
        headers.put(ProviderEvent.ROUTE_WORKSPACE, Long.toString(workspaceId));
        headers.put(ProviderEvent.ROUTE_ORIGIN, providerOrigin);
        headers.put(ProviderEvent.ROUTE_GROUP_ID, Long.toString(groupId));
        headers.put(ProviderEvent.ROUTE_GROUP_PATH, groupPath);
        headers.put(ProviderEvent.ROUTE_REGISTRATION, registration.toString());
        headers.put(ProviderEvent.ROUTE_HOOK, hook.toString());
        if (projectId != null) headers.put(ProviderEvent.ROUTE_PROJECT_ID, Long.toString(projectId));
        return headers;
    }

    /**
     * The route that {@link #subject} and {@link #headers()} wrote on {@code event}. It throws when a part is absent or
     * malformed.
     */
    public static GitLabWebhookRoute of(ProviderEvent event) {
        String project = event.header(ProviderEvent.ROUTE_PROJECT_ID);
        return new GitLabWebhookRoute(
                Long.parseLong(event.subject().split("\\.", -1)[2]),
                Long.parseLong(required(event, ProviderEvent.ROUTE_WORKSPACE)),
                required(event, ProviderEvent.ROUTE_ORIGIN),
                Long.parseLong(required(event, ProviderEvent.ROUTE_GROUP_ID)),
                required(event, ProviderEvent.ROUTE_GROUP_PATH),
                canonicalId(required(event, ProviderEvent.ROUTE_REGISTRATION)),
                canonicalId(required(event, ProviderEvent.ROUTE_HOOK)),
                project == null ? null : Long.valueOf(project));
    }

    private static String required(ProviderEvent event, String header) {
        return Objects.requireNonNull(event.header(header), header);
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

    public String owner() {
        return String.join(
                "\n",
                Long.toString(connectionId),
                Long.toString(workspaceId),
                providerOrigin,
                Long.toString(groupId),
                groupPath);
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
