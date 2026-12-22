package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.EgressExempt;
import de.tum.cit.aet.hephaestus.connections.api.EgressExemption;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import java.io.Serial;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

/**
 * Scope-based client for GitLab group and project hook CRUD operations.
 *
 * <p>Workspace calls read the token and URL together. Removal uses the credentials captured before disconnect.
 *
 * @see <a href="https://docs.gitlab.com/ee/api/group_level_webhooks.html">GitLab Group Webhooks API</a>
 * @see <a href="https://docs.gitlab.com/api/project_webhooks/">GitLab Project Webhooks API</a>
 */
@Service
@EgressExempt(EgressExemption.WEBHOOK_REGISTRATION)
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabWebhookClient {

    private static final Logger log = LoggerFactory.getLogger(GitLabWebhookClient.class);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private final SourceCredentials credentials;
    private final WebClient webClient;

    public GitLabWebhookClient(SourceCredentials credentials, GitLabWebClients webClientBuilder) {
        this.credentials = credentials;
        this.webClient = webClientBuilder.builder().build();
    }

    /** Resolved server URL and access token for a given scope. */
    record ScopeCredentials(String serverUrl, String token) {
        @Override
        public String toString() {
            return "ScopeCredentials[serverUrl=" + serverUrl + "]";
        }
    }

    private ScopeCredentials resolveCredentials(Long scopeId) {
        var access = credentials
                .withToken(scopeId)
                .filter(read -> read.source().kind() == IntegrationKind.GITLAB)
                .orElseThrow(() -> new IllegalStateException("No active GitLab connection for scope " + scopeId));
        String serverUrl = access.source().serverUrl();
        var bearer = access.bearer();
        if (bearer == null || bearer.token().isBlank()) {
            throw new IllegalStateException("Incomplete GitLab credentials for scope " + scopeId);
        }
        return new ScopeCredentials(GitLabWebClients.serverUrlOf(serverUrl), bearer.token());
    }

    /**
     * Registers a group-level webhook.
     *
     * @param scopeId  the workspace/scope ID
     * @param groupId  the numeric group ID
     * @param config   webhook configuration
     * @return webhook info with the assigned ID
     * @throws WebClientResponseException on API errors (e.g., 403 Forbidden)
     * @throws NotSentException when the connection has no usable credential
     */
    public WebhookInfo registerGroupWebhook(Long scopeId, long groupId, WebhookConfig config) {
        return register(scopeId, HookParent.GROUP, groupId, config);
    }

    /** Registers a project hook, which every GitLab tier offers. The payload's group-only events are ignored. */
    public WebhookInfo registerProjectWebhook(Long scopeId, long projectId, WebhookConfig config) {
        return register(scopeId, HookParent.PROJECT, projectId, config);
    }

    /** A registration that never reached GitLab, so it cannot have created a hook. */
    static final class NotSentException extends IllegalStateException {
        @Serial
        private static final long serialVersionUID = 1L;

        NotSentException(Throwable cause) {
            super("The GitLab webhook request was not sent", cause);
        }
    }

    /** GitLab answered with a success, but not with a hook listing that Hephaestus can read. */
    static final class UnreadableListingException extends IllegalStateException {
        @Serial
        private static final long serialVersionUID = 1L;

        UnreadableListingException(String message) {
            super(message);
        }
    }

    private WebhookInfo register(Long scopeId, HookParent parent, long parentId, WebhookConfig config) {
        ScopeCredentials credentials;
        try {
            credentials = resolveCredentials(scopeId);
        } catch (RuntimeException unavailable) {
            throw new NotSentException(unavailable);
        }

        Map<String, Object> response = webClient
                .post()
                .uri(credentials.serverUrl() + parent.hooks(), parentId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + credentials.token())
                .attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, scopeId)
                .bodyValue(config.toPayload())
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>() {})
                .block(REQUEST_TIMEOUT);

        if (response == null) {
            throw new IllegalStateException("Null response from GitLab when registering webhook: scopeId=" + scopeId
                    + ", " + parent + "=" + parentId);
        }

        Map<String, Object> responseBody = Objects.requireNonNull(response);
        Number idValue = (Number) responseBody.get("id");
        if (idValue == null) {
            throw new IllegalStateException(
                    "GitLab webhook response missing 'id' field: scopeId=" + scopeId + ", " + parent + "=" + parentId);
        }
        long webhookId = idValue.longValue();
        String url = (String) responseBody.get("url");
        log.info(
                "Registered GitLab webhook: scopeId={}, parent={}, parentId={}, webhookId={}",
                scopeId,
                parent,
                parentId,
                webhookId);
        return new WebhookInfo(webhookId, Objects.requireNonNull(url), (String) responseBody.get("alert_status"));
    }

    public boolean deregisterGroupWebhookWithCredentials(String serverUrl, String token, long groupId, long webhookId) {
        return deregister(serverUrl, token, HookParent.GROUP, groupId, webhookId);
    }

    public boolean deregisterProjectWebhookWithCredentials(
            String serverUrl, String token, long projectId, long webhookId) {
        return deregister(serverUrl, token, HookParent.PROJECT, projectId, webhookId);
    }

    private boolean deregister(String serverUrl, String token, HookParent parent, long parentId, long webhookId) {
        var response = webClient
                .delete()
                .uri(serverUrl + parent.hooks() + "/{hookId}", parentId, webhookId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve()
                .toBodilessEntity()
                .block(REQUEST_TIMEOUT);
        // The hook APIs document 204 as completed deletion; a 202 is only acceptance. Hidden 404 propagates.
        return Objects.requireNonNull(response).getStatusCode().value() == 204;
    }

    /** Complete, authorized group-hook listing with the captured credential, independent of resumed configuration. */
    public List<WebhookInfo> listGroupWebhooksWithCredentials(String serverUrl, String token, long groupId) {
        return Objects.requireNonNull(hooks(new ScopeCredentials(serverUrl, token), null, HookParent.GROUP, groupId)
                .block(REQUEST_TIMEOUT));
    }

    /** Complete, authorized project-hook listing with the captured credential. */
    public List<WebhookInfo> listProjectWebhooksWithCredentials(String serverUrl, String token, long projectId) {
        return Objects.requireNonNull(hooks(new ScopeCredentials(serverUrl, token), null, HookParent.PROJECT, projectId)
                .block(REQUEST_TIMEOUT));
    }

    /**
     * Whether the credential reads project {@code projectId} ({@code false} on 404). A project that GitLab answers 404
     * for, while the same credential reads the group, was deleted or moved out of the group.
     */
    public boolean projectReadableWithCredentials(String serverUrl, String token, long projectId) {
        return readable(serverUrl + "/api/v4/projects/{id}", token, projectId);
    }

    /** Whether the credential reads group {@code groupId} ({@code false} on 404). */
    public boolean groupReadableWithCredentials(String serverUrl, String token, long groupId) {
        return readable(serverUrl + "/api/v4/groups/{id}?with_projects=false", token, groupId);
    }

    private boolean readable(String uri, String token, long id) {
        try {
            webClient
                    .get()
                    .uri(uri, id)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .toBodilessEntity()
                    .block(REQUEST_TIMEOUT);
            return true;
        } catch (WebClientResponseException e) {
            if (e.getStatusCode().value() == 404) return false;
            throw e;
        }
    }

    /** Every hook of the project, across all pages. */
    public List<WebhookInfo> listProjectWebhooks(Long scopeId, long projectId) {
        return Objects.requireNonNull(hooks(resolveCredentials(scopeId), scopeId, HookParent.PROJECT, projectId)
                .block(REQUEST_TIMEOUT));
    }

    /** Where GitLab keeps a group's or a project's hooks. */
    public enum HookParent {
        GROUP("/api/v4/groups/{parentId}/hooks"),
        PROJECT("/api/v4/projects/{parentId}/hooks");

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

    public Delivery latestDelivery(Long scopeId, HookParent parent, long parentId, long hookId) {
        ScopeCredentials credentials = resolveCredentials(scopeId);
        try {
            var events = webClient
                    .get()
                    .uri(credentials.serverUrl() + parent.hooks() + "/{hookId}/events?per_page=1", parentId, hookId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + credentials.token())
                    .attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, scopeId)
                    .retrieve()
                    .bodyToMono(new ParameterizedTypeReference<List<HookEvent>>() {})
                    .block(REQUEST_TIMEOUT);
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

    private record HookPage(List<WebhookInfo> hooks, int next) {}

    private Mono<List<WebhookInfo>> hooks(
            ScopeCredentials credentials, @Nullable Long scopeId, HookParent parent, long parentId) {
        return hookPage(credentials, scopeId, parent, parentId, 1)
                .expand(page ->
                        page.next() == 0 ? Mono.empty() : hookPage(credentials, scopeId, parent, parentId, page.next()))
                .concatMapIterable(HookPage::hooks)
                .collectList();
    }

    private Mono<HookPage> hookPage(
            ScopeCredentials credentials, @Nullable Long scopeId, HookParent parent, long parentId, int page) {
        var request = webClient
                .get()
                .uri(credentials.serverUrl() + parent.hooks() + "?per_page=100&page={page}", parentId, page)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + credentials.token());
        if (scopeId != null) request = request.attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, scopeId);
        return request.retrieve()
                .toEntity(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
                .map(response -> {
                    List<Map<String, Object>> body = response.getBody();
                    if (body == null) throw new UnreadableListingException("GitLab did not return its hooks");
                    List<WebhookInfo> hooks =
                            body.stream().map(GitLabWebhookClient::listedHook).toList();
                    return new HookPage(hooks, nextPage(response.getHeaders().getFirst("X-Next-Page"), page));
                });
    }

    /** The page that GitLab names after {@code page}, or 0 after the last one. */
    private static int nextPage(@Nullable String header, int page) {
        if (header == null || header.isBlank()) return 0;
        int next;
        try {
            next = Integer.parseInt(header);
        } catch (NumberFormatException malformed) {
            throw new UnreadableListingException("Invalid GitLab hook page");
        }
        if (next != 0 && next <= page) throw new UnreadableListingException("Invalid GitLab hook page");
        return next;
    }

    private static WebhookInfo listedHook(Map<String, Object> hook) {
        Object id = hook.get("id");
        Object url = hook.get("url");
        if (!(id instanceof Number number) || !(url instanceof String address)) {
            throw new UnreadableListingException("GitLab returned an incomplete hook");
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
    public Optional<WebhookInfo> getGroupWebhook(Long scopeId, long groupId, long webhookId) {
        return get(scopeId, HookParent.GROUP, groupId, webhookId);
    }

    /** The project hook with this id, or empty when GitLab answers 404. */
    public Optional<WebhookInfo> getProjectWebhook(Long scopeId, long projectId, long webhookId) {
        return get(scopeId, HookParent.PROJECT, projectId, webhookId);
    }

    private Optional<WebhookInfo> get(Long scopeId, HookParent parent, long parentId, long webhookId) {
        ScopeCredentials credentials = resolveCredentials(scopeId);

        try {
            Map<String, Object> response = webClient
                    .get()
                    .uri(credentials.serverUrl() + parent.hooks() + "/{hookId}", parentId, webhookId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + credentials.token())
                    .attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, scopeId)
                    .retrieve()
                    .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>() {})
                    .block(REQUEST_TIMEOUT);

            if (response == null) {
                return Optional.empty();
            }

            Map<String, Object> responseBody = Objects.requireNonNull(response);
            Number idValue = (Number) responseBody.get("id");
            if (idValue == null) {
                return Optional.empty();
            }
            long id = idValue.longValue();
            String url = (String) responseBody.get("url");
            return Optional.of(
                    new WebhookInfo(id, Objects.requireNonNull(url), (String) responseBody.get("alert_status")));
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
    public List<WebhookInfo> listGroupWebhooks(Long scopeId, long groupId) {
        ScopeCredentials credentials = resolveCredentials(scopeId);

        List<Map<String, Object>> response = webClient
                .get()
                .uri(credentials.serverUrl() + "/api/v4/groups/{groupId}/hooks?per_page=100", groupId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + credentials.token())
                .attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, scopeId)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
                .block(REQUEST_TIMEOUT);

        if (response == null) {
            return List.of();
        }

        return Objects.requireNonNull(response).stream()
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
     * 403), a hidden or missing parent (404), or the rate limit (429). Another status, such as a timeout answer
     * (408), leaves the outcome open.
     */
    static boolean isRefusal(HttpStatusCode status) {
        return switch (status.value()) {
            case 400, 401, 403, 404, 422, 429 -> true;
            default -> false;
        };
    }

    /**
     * A GitLab group or project hook as read back from the API.
     *
     * @param id          the numeric hook id
     * @param url         the delivery URL
     * @param alertStatus the hook's delivery health from GitLab's project/group hooks API —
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
         * Whether GitLab has auto-disabled this hook (terminal {@code "disabled"} state). A disabled
         * hook still exists on GitLab — so a mere existence check passes forever — but no longer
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
