package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback.GitLabMrResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.context.commands.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback.GitLabMrResolver.MrCoordinates;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The REST calls on notes and discussions that the summary, line note and thread resolution writers make: one exchange
 * that holds every write to the restore hold, and the token's own account.
 */
@Component
@ConditionalOnServerRole
@OutboundEgressGateway
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
class GitLabNotesApi {

    static final JsonMapper MAPPER = new JsonMapper();

    /** One note of an item. The client knows a limit of GitLab by this text. */
    static final String NOTE = "/notes/{note}";

    private final OutboundEgressGuard egressGuard;

    GitLabNotesApi(OutboundEgressGuard egressGuard) {
        this.egressGuard = egressGuard;
    }

    /**
     * @param reply what the answer means
     * @param json the body of a success, or null when it has none
     */
    record Answer(ProviderReply reply, @Nullable JsonNode json, String text) {
        // Only a refusal specific to the position permits a change of placement.
        boolean refusedPosition() {
            if (!(reply instanceof ProviderReply.Failed failed) || failed.kind() != ProviderReply.FailureKind.CLIENT)
                return false;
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
     * A refusal is an answer; only transport failures and timeouts leave the outcome unknown to the caller.
     *
     * @throws ProviderReply.ThrottleException if GitLab limits a read. A limited write is an answer: GitLab stored
     *     nothing
     */
    Answer exchange(HttpMethod method, Request target, @Nullable Map<String, Object> body) {
        try {
            var answer = HttpMethod.GET.equals(method)
                    ? target.gitlab().read(GRAPHQL_TIMEOUT, String.class, target.uri(), target.variables())
                    : write(target, method, body);
            String text = Objects.requireNonNullElse(answer.getBody(), "");
            // A 204 such as bulk_publish's carries no body, so only a non-empty success body is JSON.
            boolean success = answer.getStatusCode().is2xxSuccessful();
            return success
                    ? new Answer(new ProviderReply.Ok(), text.isBlank() ? null : MAPPER.readTree(text), text)
                    : new Answer(new ProviderReply.Failed("No success"), null, text);
        } catch (ProviderReply.ThrottleException limited) {
            if (HttpMethod.GET.equals(method)) throw limited;
            return new Answer(new ProviderReply.Throttled(limited.until()), null, "");
        } catch (WebClientResponseException refusal) {
            return new Answer(
                    ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now()),
                    null,
                    refusal.getResponseBodyAsString());
        }
    }

    private ResponseEntity<String> write(Request target, HttpMethod method, @Nullable Map<String, Object> body) {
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
    static String projectUrl(GitLabCalls.Access access, MrCoordinates mr) {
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
        return read.reply() instanceof ProviderReply.NotFound
                && GitLabDiscussionNotes.NOTE_ABSENT.matcher(read.text()).matches();
    }

    /** Whether the account can read the merge request or issue at {@code item}. */
    boolean readable(Request item, int iid) {
        Answer answer = exchange(HttpMethod.GET, item, null);
        JsonNode json = answer.json();
        return json != null
                && json.path("iid").isIntegralNumber()
                && json.path("iid").longValue() == iid;
    }

    // The token's own account is the only author whose copy a correction may edit.
    long currentUser(Request user) {
        Answer answer = exchange(HttpMethod.GET, user, null);
        JsonNode json = answer.json();
        if (json == null
                || !json.path("id").isIntegralNumber()
                || json.path("id").longValue() <= 0)
            throw new FeedbackDeliveryException("The GitLab account could not be read");
        return json.path("id").longValue();
    }
}
