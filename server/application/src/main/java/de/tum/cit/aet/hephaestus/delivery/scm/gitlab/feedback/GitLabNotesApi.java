package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import static de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.GitLabMrResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.GitLabMrResolver.MrCoordinates;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.delivery.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService.ServerAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The REST calls on notes and discussions that the summary, line note and thread resolution writers make: one exchange
 * that holds every write to Silent Mode, and the token's own account.
 */
@Component
@ConditionalOnServerRole
@OutboundEgressGateway
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
class GitLabNotesApi {

    static final JsonMapper MAPPER = new JsonMapper();

    private final GitLabGraphQlClientProvider gitLabProvider;
    private final OutboundEgressGuard egressGuard;

    GitLabNotesApi(GitLabGraphQlClientProvider gitLabProvider, OutboundEgressGuard egressGuard) {
        this.gitLabProvider = gitLabProvider;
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

    /**
     * A status is an answer; only transport failures and timeouts leave the outcome unknown to the caller.
     *
     * @throws ProviderReply.ThrottleException if GitLab limits a read. A limited write is an answer: GitLab stored
     *     nothing
     */
    Answer exchange(long scopeId, HttpMethod method, Request target, @Nullable Map<String, Object> body) {
        try {
            var answer = HttpMethod.GET.equals(method)
                    ? target.gitlab().read(GRAPHQL_TIMEOUT, String.class, target.uri(), target.variables())
                    : write(target, method, body);
            gitLabProvider.updateRateLimit(scopeId, answer.getHeaders());
            String text = Objects.requireNonNullElse(answer.getBody(), "");
            // A 204 such as bulk_publish's carries no body, so only a non-empty success body is JSON.
            boolean success = answer.getStatusCode().is2xxSuccessful();
            return new Answer(
                    answer.getStatusCode().value(), success && !text.isBlank() ? MAPPER.readTree(text) : null, text);
        } catch (WebClientResponseException refusal) {
            gitLabProvider.updateRateLimit(scopeId, refusal.getHeaders());
            return new Answer(refusal.getStatusCode().value(), null, refusal.getResponseBodyAsString());
        }
    }

    private ResponseEntity<String> write(Request target, HttpMethod method, @Nullable Map<String, Object> body) {
        try {
            return target.gitlab()
                    .send(
                            GRAPHQL_TIMEOUT,
                            operation -> egressGuard.requireDeliveryAllowed(operation),
                            "scm.rest.gitlab." + method.name().toLowerCase(Locale.ROOT),
                            method,
                            body,
                            String.class,
                            target.uri(),
                            target.variables());
        } catch (ProviderReply.ThrottleException limited) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
    }

    /** An address below GitLab's API, with the access that may read it. */
    record Request(GitLabCalls.Access gitlab, String uri, List<Object> path) {
        Object[] variables() {
            return path.toArray();
        }

        void checkLimit(HttpMethod method) {
            gitlab.checkLimit(method, uri);
        }
    }

    /** For the merge request itself when {@code path} is empty, else for what {@code path} names below it. */
    static Request mergeRequest(GitLabCalls.Access gitlab, MrCoordinates mr, String path, Object... variables) {
        return below(gitlab, "merge_requests", mr, path, variables);
    }

    static Request issue(GitLabCalls.Access gitlab, MrCoordinates issue, String path, Object... variables) {
        return below(gitlab, "issues", issue, path, variables);
    }

    private static Request below(
            GitLabCalls.Access gitlab, String items, MrCoordinates item, String path, Object... variables) {
        var all = new ArrayList<Object>(List.of(item.projectPath(), item.iid()));
        all.addAll(List.of(variables));
        return new Request(gitlab, "/projects/{project}/" + items + "/{iid}" + path, all);
    }

    /** The project's page. Each segment is encoded on its own, so the slashes of the namespace stay. */
    static String projectUrl(ServerAccess access, MrCoordinates mr) {
        return access.serverUrl() + "/" + GitLabDiscussionNotes.encodedPath(mr.projectPath());
    }

    static Request discussion(GitLabCalls.Access gitlab, MrCoordinates mr, String discussion) {
        return mergeRequest(gitlab, mr, "/discussions/{discussion}", discussion);
    }

    static Request account(GitLabCalls.Access gitlab) {
        return new Request(gitlab, "/user", List.of());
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
