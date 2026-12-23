package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import static de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.GitLabMrResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.GitLabMrResolver.MrCoordinates;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.delivery.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService.ServerAccess;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The REST calls on notes and discussions that the summary, line note and thread resolution writers make: one
 * authorized exchange that records the rate limit and holds every write to Silent Mode, and the token's own account.
 */
@Component
@ConditionalOnServerRole
@OutboundEgressGateway
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
class GitLabNotesApi {

    static final JsonMapper MAPPER = new JsonMapper();

    private final GitLabGraphQlClientProvider gitLabProvider;
    private final WebClient rest;
    private final OutboundEgressGuard egressGuard;

    GitLabNotesApi(GitLabGraphQlClientProvider gitLabProvider, GitLabWebClients rest, OutboundEgressGuard egressGuard) {
        this.gitLabProvider = gitLabProvider;
        this.rest = rest.builder().build();
        this.egressGuard = egressGuard;
    }

    record Answer(int status, @Nullable JsonNode json, String text) {
        // Only a refusal specific to the position permits a change of placement.
        boolean refusedPosition() {
            if (status != 400 && status != 422) return false;
            try {
                var message = MAPPER.readTree(text).path("message");
                var errors = message.path("position");
                if (message.size() != 1 || !errors.isArray() || errors.isEmpty()) return false;
                for (var error : errors) {
                    if (!error.isString() || error.asString().isBlank()) return false;
                }
                return true;
            } catch (JacksonException malformed) {
                return false;
            }
        }
    }

    // A status is an answer; only transport failures and timeouts leave the outcome unknown to the caller.
    Answer exchange(long scopeId, HttpMethod method, Request target, @Nullable Map<String, Object> body) {
        // Every REST write asks here too, as every attempt of a GraphQL mutation asks its ProviderWriteGuard.
        if (!HttpMethod.GET.equals(method))
            egressGuard.requireDeliveryAllowed(
                    "scm.rest.gitlab." + method.name().toLowerCase(Locale.ROOT));
        var request = rest.method(method)
                .uri(target.uri())
                .header(HttpHeaders.AUTHORIZATION, target.authorization())
                .attribute(GitLabWebClients.SCOPE_ID_ATTRIBUTE, scopeId);
        WebClient.RequestHeadersSpec<?> spec = body == null
                ? request
                : request.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        Answer answer = spec.exchangeToMono(response -> {
                    gitLabProvider.updateRateLimit(scopeId, response.headers().asHttpHeaders());
                    int status = response.statusCode().value();
                    // A 204 such as bulk_publish's carries no body, so only a non-empty success body is JSON.
                    boolean success = response.statusCode().is2xxSuccessful();
                    return response.bodyToMono(String.class)
                            .defaultIfEmpty("")
                            .map(text -> new Answer(
                                    status, success && !text.isBlank() ? MAPPER.readTree(text) : null, text));
                })
                .block(GRAPHQL_TIMEOUT);
        if (answer == null) throw new IllegalStateException("GitLab answered without a response");
        return answer;
    }

    record Request(URI uri, String authorization) {}

    /** For the merge request itself when {@code path} is empty, else for what {@code path} names below it. */
    static Request mergeRequest(ServerAccess access, MrCoordinates mr, String path) {
        return authorized(access, GitLabDiffVersionReader.mergeRequestApi(access.serverUrl(), mr) + path);
    }

    /** The project's page. Each segment is encoded on its own, so the slashes of the namespace stay. */
    static String projectUrl(ServerAccess access, MrCoordinates mr) {
        return access.serverUrl() + "/" + GitLabDiscussionNotes.encodedPath(mr.projectPath());
    }

    static Request discussion(ServerAccess access, MrCoordinates mr, String discussion) {
        return mergeRequest(access, mr, "/discussions/" + discussion);
    }

    static Request account(ServerAccess access) {
        return authorized(access, access.serverUrl().replaceAll("/+$", "") + "/api/v4/user");
    }

    static Request authorized(ServerAccess access, String url) {
        return new Request(URI.create(url), "Bearer " + access.token());
    }

    /** Whether GitLab found nothing at the address. It proves absence only while the item is {@link #readable}. */
    static boolean notFound(Answer read) {
        return read.status() == 404
                && GitLabDiscussionNotes.NOTE_ABSENT.matcher(read.text()).matches();
    }

    /** Whether the account can read the merge request or issue at {@code item}. */
    boolean readable(long scopeId, Request item, int iid) {
        Answer answer = exchange(scopeId, HttpMethod.GET, item, null);
        JsonNode json = answer.status() == 200 ? answer.json() : null;
        return json != null
                && json.path("iid").isIntegralNumber()
                && json.path("iid").longValue() == iid;
    }

    // The token's own account is the only author whose copy a correction may edit.
    long currentUser(long scopeId, Request user) {
        Answer answer = exchange(scopeId, HttpMethod.GET, user, null);
        JsonNode json = answer.json();
        if (answer.status() != 200
                || json == null
                || !json.path("id").isIntegralNumber()
                || json.path("id").longValue() <= 0)
            throw new FeedbackDeliveryException("The GitLab account could not be read");
        return json.path("id").longValue();
    }
}
