package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EgressExempt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EgressExemption;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabClient;
import java.io.Serial;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.codec.DecodingException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.databind.JsonNode;

/**
 * Scope-based client for GitLab group and project webhook CRUD operations.
 *
 * <p>Workspace calls read the token and URL together. Removal uses the credentials captured before disconnect.
 *
 * @see <a href="https://docs.gitlab.com/ee/api/group_level_webhooks.html">GitLab Group Webhooks API</a>
 * @see <a href="https://docs.gitlab.com/api/project_webhooks/">GitLab Project Webhooks API</a>
 */
@Service
@EgressExempt(EgressExemption.WEBHOOK_REGISTRATION)
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class GitLabWebhookClient {

    private static final Logger log = LoggerFactory.getLogger(GitLabWebhookClient.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    /** The restore hold blocks feedback. Whether a webhook may change is decided before the call. */
    private static final ProviderWriteGuard NO_FEEDBACK = operation -> {};

    private static final ParameterizedTypeReference<Map<String, Object>> HOOK = new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<Map<String, Object>>> HOOKS =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<HookEvent>> EVENTS = new ParameterizedTypeReference<>() {};

    private final GitLabClient gitlab;

    /**
     * Registers a group-level webhook.
     *
     * @param scopeId  the workspace/scope ID
     * @param groupId  the numeric group ID
     * @param config   webhook configuration
     * @return webhook info with the assigned ID
     * @throws WebClientResponseException on API errors (e.g., 403 Forbidden)
     * @throws NotSentException when the connection has no usable credential or ends before the request leaves
     */
    public WebhookInfo registerGroupWebhook(long scopeId, long connectionId, long groupId, WebhookConfig config) {
        return register(scopeId, connectionId, HookParent.GROUP, groupId, config);
    }

    /** Registers a project webhook, which every GitLab tier offers. The payload's group-only events are ignored. */
    public WebhookInfo registerProjectWebhook(long scopeId, long connectionId, long projectId, WebhookConfig config) {
        return register(scopeId, connectionId, HookParent.PROJECT, projectId, config);
    }

    /** A request that never reached GitLab, so it changed nothing. */
    public static final class NotSentException extends IllegalStateException {
        @Serial
        private static final long serialVersionUID = 1L;

        NotSentException(Throwable cause) {
            super("The GitLab webhook request was not sent", cause);
        }
    }

    private WebhookInfo register(
            long scopeId, long connectionId, HookParent parent, long parentId, WebhookConfig config) {
        GitLabCalls.Access access;
        try {
            access = gitlab.ofWorkspace(scopeId, connectionId);
        } catch (RuntimeException unavailable) {
            throw new NotSentException(unavailable);
        }

        JsonNode response;
        try {
            response = access.send(
                            REQUEST_TIMEOUT,
                            NO_FEEDBACK,
                            "gitlab.webhook.create",
                            HttpMethod.POST,
                            config.toPayload(),
                            JsonNode.class,
                            parent.hooks(),
                            parentId)
                    .getBody();
        } catch (ConnectionEndedException ended) {
            throw new NotSentException(ended);
        }

        if (response == null) {
            throw new IllegalStateException("Null response from GitLab when registering webhook: scopeId=" + scopeId
                    + ", " + parent + "=" + parentId);
        }

        if (!response.path("id").isNumber()) {
            throw new IllegalStateException(
                    "GitLab webhook response missing 'id' field: scopeId=" + scopeId + ", " + parent + "=" + parentId);
        }
        long webhookId = response.path("id").longValue();
        log.info(
                "Registered GitLab webhook: scopeId={}, parent={}, parentId={}, webhookId={}",
                scopeId,
                parent,
                parentId,
                webhookId);
        return new WebhookInfo(
                webhookId,
                response.path("url").stringValueOpt().orElseThrow(),
                response.path("alert_status").stringValue(null));
    }

    /** Asks {@code permit} only when no limit holds the removal back, so a permit means that the request leaves. */
    public boolean deregisterGroupWebhookWithCredentials(
            String serverUrl, String token, long groupId, long webhookId, ProviderWriteGuard permit) {
        return deregister(serverUrl, token, HookParent.GROUP, groupId, webhookId, permit);
    }

    /** Asks {@code permit} as {@link #deregisterGroupWebhookWithCredentials} does. */
    public boolean deregisterProjectWebhookWithCredentials(
            String serverUrl, String token, long projectId, long webhookId, ProviderWriteGuard permit) {
        return deregister(serverUrl, token, HookParent.PROJECT, projectId, webhookId, permit);
    }

    private boolean deregister(
            String serverUrl,
            String token,
            HookParent parent,
            long parentId,
            long webhookId,
            ProviderWriteGuard permit) {
        var response = access(serverUrl, token)
                .send(
                        REQUEST_TIMEOUT,
                        permit,
                        "gitlab.webhook.delete",
                        HttpMethod.DELETE,
                        null,
                        Void.class,
                        parent.hooks() + "/{hookId}",
                        parentId,
                        webhookId);
        // The webhook APIs document 204 as completed deletion; a 202 is only acceptance. Hidden 404 propagates.
        return response.getStatusCode().value() == 204;
    }

    /** @throws NotSentException when the server no longer accepts this address, for example a private host */
    private GitLabCalls.Access access(String serverUrl, String token) {
        try {
            return gitlab.ofToken(serverUrl, token);
        } catch (IllegalArgumentException refused) {
            throw new NotSentException(refused);
        }
    }

    /** Complete, authorized group-hook listing with the captured credential, independent of resumed configuration. */
    public List<WebhookInfo> listGroupWebhooksWithCredentials(String serverUrl, String token, long groupId) {
        return hooks(access(serverUrl, token), HookParent.GROUP, groupId);
    }

    /** Complete, authorized project-hook listing with the captured credential. */
    public List<WebhookInfo> listProjectWebhooksWithCredentials(String serverUrl, String token, long projectId) {
        return hooks(access(serverUrl, token), HookParent.PROJECT, projectId);
    }

    /**
     * Whether the credential reads project {@code projectId} ({@code false} on 404). A project that GitLab answers 404
     * for, while the same credential reads the group, was deleted or moved out of the group.
     */
    public boolean projectReadableWithCredentials(String serverUrl, String token, long projectId) {
        return readable(access(serverUrl, token), "/projects/{id}", projectId);
    }

    /** Whether the credential reads group {@code groupId} ({@code false} on 404). */
    public boolean groupReadableWithCredentials(String serverUrl, String token, long groupId) {
        return readable(access(serverUrl, token), "/groups/{id}?with_projects=false", groupId);
    }

    private static boolean readable(GitLabCalls.Access access, String uri, long id) {
        try {
            access.read(REQUEST_TIMEOUT, Void.class, uri, id);
            return true;
        } catch (WebClientResponseException e) {
            if (e.getStatusCode().value() == 404) return false;
            throw e;
        }
    }

    /** Every webhook of the project, across all pages. */
    public List<WebhookInfo> listProjectWebhooks(long scopeId, long connectionId, long projectId) {
        return hooks(gitlab.ofWorkspace(scopeId, connectionId), HookParent.PROJECT, projectId);
    }

    /** Where GitLab keeps a group's or a project's webhooks. */
    public enum HookParent {
        GROUP("/groups/{parentId}/hooks"),
        PROJECT("/projects/{parentId}/hooks");

        private final String hooks;

        HookParent(String hooks) {
            this.hooks = hooks;
        }

        String hooks() {
            return hooks;
        }
    }

    public enum Delivery {
        SUCCESS,
        NO_EVENTS,
        UNKNOWN,
        CONNECTION_ERROR,
        HTTP_ERROR
    }

    // GitLab returns the entire event, including request headers and private work. Read only the outcome.
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record HookEvent(
            @JsonProperty("response_status") @Nullable String status) {
        Delivery outcome() {
            // GitLab omits the transport exception from the events API, including for TLS failures.
            if ("internal error".equals(status)) return Delivery.CONNECTION_ERROR;
            if (status == null || !status.matches("[1-5][0-9]{2}")) return Delivery.UNKNOWN;
            return status.startsWith("2") ? Delivery.SUCCESS : Delivery.HTTP_ERROR;
        }
    }

    public Delivery latestDelivery(long scopeId, long connectionId, HookParent parent, long parentId, long hookId) {
        var access = gitlab.ofWorkspace(scopeId, connectionId);
        try {
            var events = access.read(
                            REQUEST_TIMEOUT, EVENTS, parent.hooks() + "/{hookId}/events?per_page=1", parentId, hookId)
                    .getBody();
            if (events == null) return Delivery.UNKNOWN;
            return events.isEmpty() ? Delivery.NO_EVENTS : events.getFirst().outcome();
        } catch (RuntimeException e) {
            // An unsupported endpoint or an unreadable event says nothing about delivery.
            log.debug(
                    "GitLab webhook history unavailable: scopeId={}, parent={}, webhookId={}, cause={}",
                    scopeId,
                    parent,
                    hookId,
                    e.getClass().getSimpleName());
            return Delivery.UNKNOWN;
        }
    }

    private static List<WebhookInfo> hooks(GitLabCalls.Access access, HookParent parent, long parentId) {
        List<WebhookInfo> hooks = new ArrayList<>();
        int page = 1;
        while (page != 0) {
            var response =
                    access.read(REQUEST_TIMEOUT, HOOKS, parent.hooks() + "?per_page=100&page={page}", parentId, page);
            var body = response.getBody();
            if (body == null) throw new DecodingException("GitLab did not return its webhooks");
            body.stream().map(GitLabWebhookClient::listedHook).forEach(hooks::add);
            page = nextPage(response.getHeaders().getFirst("X-Next-Page"), page);
        }
        return hooks;
    }

    /** The page that GitLab names after {@code page}, or 0 after the last one. */
    private static int nextPage(@Nullable String header, int page) {
        if (header == null || header.isBlank()) return 0;
        int next;
        try {
            next = Integer.parseInt(header);
        } catch (NumberFormatException malformed) {
            throw new DecodingException("Invalid GitLab webhook page", malformed);
        }
        if (next != 0 && next <= page) throw new DecodingException("Invalid GitLab webhook page");
        return next;
    }

    private static WebhookInfo listedHook(Map<String, Object> hook) {
        Object id = hook.get("id");
        Object url = hook.get("url");
        if (!(id instanceof Number number) || !(url instanceof String address)) {
            throw new DecodingException("GitLab returned an incomplete webhook");
        }
        return new WebhookInfo(number.longValue(), address, hook.get("alert_status") instanceof String s ? s : null);
    }

    /**
     * Gets a specific group webhook by ID.
     *
     * @param scopeId   the workspace/scope ID
     * @param groupId   the numeric group ID
     * @param webhookId the webhook ID
     * @return the webhook info, or empty if not found (404)
     */
    public Optional<WebhookInfo> getGroupWebhook(long scopeId, long connectionId, long groupId, long webhookId) {
        return get(scopeId, connectionId, HookParent.GROUP, groupId, webhookId);
    }

    /** The project webhook with this id, or empty when GitLab answers 404. */
    public Optional<WebhookInfo> getProjectWebhook(long scopeId, long connectionId, long projectId, long webhookId) {
        return get(scopeId, connectionId, HookParent.PROJECT, projectId, webhookId);
    }

    private Optional<WebhookInfo> get(
            long scopeId, long connectionId, HookParent parent, long parentId, long webhookId) {
        var access = gitlab.ofWorkspace(scopeId, connectionId);

        try {
            Map<String, Object> response = access.read(
                            REQUEST_TIMEOUT, HOOK, parent.hooks() + "/{hookId}", parentId, webhookId)
                    .getBody();

            if (response == null) {
                return Optional.empty();
            }

            Number idValue = (Number) response.get("id");
            if (idValue == null) {
                return Optional.empty();
            }
            long id = idValue.longValue();
            String url = (String) response.get("url");
            return Optional.of(new WebhookInfo(id, Objects.requireNonNull(url), (String) response.get("alert_status")));
        } catch (WebClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    /**
     * Lists all group-level webhooks.
     *
     * @param scopeId the workspace/scope ID
     * @param groupId the numeric group ID
     * @return list of webhook info
     */
    public List<WebhookInfo> listGroupWebhooks(long scopeId, long connectionId, long groupId) {
        var response = gitlab.ofWorkspace(scopeId, connectionId)
                .read(REQUEST_TIMEOUT, HOOKS, HookParent.GROUP.hooks() + "?per_page=100", groupId)
                .getBody();

        if (response == null) {
            return List.of();
        }

        return response.stream()
                .filter(hook -> hook.get("id") != null)
                .map(hook -> new WebhookInfo(
                        ((Number) hook.get("id")).longValue(),
                        Objects.requireNonNull((String) hook.get("url")),
                        (String) hook.get("alert_status")))
                .toList();
    }

    /**
     * Checks whether a 401, 403, or 404 response indicates an authentication/permission
     * issue or a missing resource (as opposed to a transient failure).
     *
     * <p>Includes 401 (Unauthorized) because an expired or invalid token is non-retryable.
     * Note: 404 may indicate either a missing resource or that the caller lacks
     * permission to view it (GitLab returns 404 for unauthorized access to private resources).
     */
    public static boolean isPermissionOrNotFoundError(HttpStatusCode status) {
        return status.value() == 401 || status.value() == 403 || status.value() == 404;
    }

    /**
     * Whether GitLab refused a creation before it stored anything: an invalid request (400 or 422), the token (401 or
     * 403), or a hidden or missing parent (404). Another status, such as a timeout answer (408), leaves the outcome open. A
     * limit is no status here: the client throws a {@link ProviderReply.ThrottleException}.
     */
    static boolean isRefusal(HttpStatusCode status) {
        return switch (status.value()) {
            case 400, 401, 403, 404, 422 -> true;
            default -> false;
        };
    }

    /**
     * A refusal of this one webhook that the same request meets again. A refused token (401) concerns every request, has
     * its own problem, and can be accepted again.
     */
    static boolean isLastingRefusal(HttpStatusCode status) {
        return isRefusal(status) && status.value() != 401;
    }

    /**
     * A GitLab group or project webhook as read back from the API.
     *
     * @param id          the numeric webhook id
     * @param url         the delivery URL
     * @param alertStatus the webhook's delivery health from GitLab's project/group webhooks API —
     *                    {@code "executable"} (healthy), {@code "disabled"} (auto-disabled after
     *                    repeated failures — GitLab keeps the row but stops delivering), or
     *                    {@code "temporarily_disabled"} (transient backoff GitLab auto-recovers).
     *                    {@code null} when the field is absent (older GitLab, or the register response).
     * @see <a href="https://docs.gitlab.com/ee/api/group_level_webhooks.html">GitLab Group Webhooks API</a>
     */
    public record WebhookInfo(long id, String url, @Nullable String alertStatus) {
        /** Two-arg convenience for callers/tests that don't care about delivery health. */
        public WebhookInfo(long id, String url) {
            this(id, url, null);
        }

        /**
         * Whether GitLab has auto-disabled this webhook (terminal {@code "disabled"} state). A disabled
         * webhook still exists on GitLab — so a mere existence check passes forever — but no longer
         * delivers, which is exactly the invisible-failure the health check must heal. The transient
         * {@code "temporarily_disabled"} backoff is deliberately excluded: GitLab re-enables it on its
         * own, so re-registering on it would only churn.
         */
        public boolean isDisabled() {
            return "disabled".equals(alertStatus);
        }
    }

    /**
     * Webhook configuration payload matching the GitLab API contract.
     *
     * @see <a href="https://docs.gitlab.com/ee/api/group_level_webhooks.html#add-a-group-hook">Add Group Hook</a>
     */
    public record WebhookConfig(
            String url,
            String token,
            boolean mergeRequestsEvents,
            boolean issuesEvents,
            boolean confidentialIssuesEvents,
            boolean noteEvents,
            boolean confidentialNoteEvents,
            boolean pushEvents,
            boolean tagPushEvents,
            boolean pipelineEvents,
            boolean milestoneEvents,
            boolean memberEvents,
            boolean subgroupEvents,
            boolean projectEvents,
            boolean enableSslVerification) {
        @Override
        public String toString() {
            return "WebhookConfig[url=" + url + ", token=***]";
        }

        public Map<String, Object> toPayload() {
            // Map.ofEntries used because Map.of supports at most 10 entries
            return Map.ofEntries(
                    Map.entry("url", url),
                    Map.entry("token", token),
                    Map.entry("merge_requests_events", mergeRequestsEvents),
                    Map.entry("issues_events", issuesEvents),
                    Map.entry("confidential_issues_events", confidentialIssuesEvents),
                    Map.entry("note_events", noteEvents),
                    Map.entry("confidential_note_events", confidentialNoteEvents),
                    Map.entry("push_events", pushEvents),
                    Map.entry("tag_push_events", tagPushEvents),
                    Map.entry("pipeline_events", pipelineEvents),
                    Map.entry("milestone_events", milestoneEvents),
                    Map.entry("member_events", memberEvents),
                    Map.entry("subgroup_events", subgroupEvents),
                    Map.entry("project_events", projectEvents),
                    Map.entry("enable_ssl_verification", enableSslVerification));
        }
    }
}
