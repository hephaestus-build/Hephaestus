package de.tum.cit.aet.hephaestus.context.integrations.github.commands.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues.Held;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues.Limited;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues.Refused;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues.Unknown;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.AppInstallations;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The GitHub App's REST and GraphQL calls for {@link GitHubProductFeedbackIssues}, and the readers that refuse an
 * incomplete answer.
 */
@OutboundEgressGateway
final class GitHubProductFeedbackApi {

    private static final Pattern ISSUE =
            Pattern.compile("https://[^/]+/(repositories/[0-9]+|repos/[\\w.-]+/[\\w.-]+)/issues/[0-9]+");
    private static final Pattern NEXT_LINK = Pattern.compile("<([^>]+)>;\\s*rel=\"next\"");

    private static final JsonMapper JSON = JsonMapper.shared();
    private static final Duration LONGEST = Duration.ofSeconds(20);
    private static final String WITHOUT_ANSWER =
            "GitHub request outcome is unknown after a transport or response error.";

    private final GitHubCalls calls;
    private final AppInstallations installations;
    private final OutboundEgressGuard egress;

    GitHubProductFeedbackApi(GitHubCalls calls, AppInstallations installations, OutboundEgressGuard egress) {
        this.calls = calls;
        this.installations = installations;
        this.egress = egress;
    }

    String appLogin() {
        return ask(installations::appLogin);
    }

    List<Long> installationIds() {
        return ask(installations::ids);
    }

    Optional<Long> installationOfRepository(String fullName) {
        return ask(() -> installations.ofRepository(fullName));
    }

    private static <T> T ask(Supplier<T> question) {
        try {
            return question.get();
        } catch (RuntimeException failure) {
            throw providerFailure(failure, "GitHub gave no complete answer about the App.");
        }
    }

    private static RuntimeException providerFailure(RuntimeException failure, String withoutAnswer) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            // A GraphQL client puts what the writer's guard throws below its own failure.
            if (cause instanceof Held held) return held;
            if (cause instanceof ProviderReply.ThrottleException limit) return limited(limit);
            if (cause instanceof WebClientResponseException response) {
                return refusal(response, failure);
            }
        }
        return new Unknown(withoutAnswer, failure);
    }

    /** Silent Mode holds every write before it reaches GitHub; the caller waits without spending an attempt. */
    void allowWrite(String operation) {
        if (!egress.deliveryAllowed(operation)) throw new Held("Silent Mode holds product feedback writes.");
    }

    /** Empty when the App cannot reach the installation, and when the installation has no such resource. */
    Optional<JsonNode> getIfReachable(long installationId, String uri, Object... variables) {
        Optional<ResponseEntity<JsonNode>> response;
        try {
            response = find(calls.ofInstallation(installationId), uri, variables);
        } catch (InstallationNotFoundException | InstallationRefusedException failure) {
            return Optional.empty();
        } catch (RuntimeException failure) {
            throw providerFailure(failure, WITHOUT_ANSWER);
        }
        return response.map(GitHubProductFeedbackApi::body);
    }

    /** Empty when the installation has no such resource. */
    Optional<JsonNode> getOptional(long installationId, String uri, Object... variables) {
        return in(installationId, github -> find(github, uri, variables)).map(GitHubProductFeedbackApi::body);
    }

    ResponseEntity<JsonNode> get(long installationId, String uri, Object... variables) {
        return in(installationId, github -> github.read(LONGEST, JsonNode.class, uri, variables));
    }

    ResponseEntity<JsonNode> send(
            long installationId, String operation, HttpMethod method, String uri, Map<String, Object> payload) {
        allowWrite(operation);
        return in(installationId, github -> write(github, operation, method, uri, payload));
    }

    /**
     * Changes an issue where it is now. GitHub answers 301 for an issue that somebody transferred, and the old place
     * changes nothing. It goes on once, and only to an issue. {@link GitHubCalls} sends nothing to another server.
     */
    void patchIssue(long installationId, String operation, String uri, Map<String, Object> payload) {
        allowWrite(operation);
        in(installationId, github -> {
            String place;
            try {
                return write(github, operation, HttpMethod.PATCH, uri, payload);
            } catch (WebClientResponseException redirect) {
                if (!moved(redirect)) throw redirect;
                place = redirect.getHeaders().getFirst(HttpHeaders.LOCATION);
                if (place == null || !ISSUE.matcher(place).matches()) throw unreachable(redirect);
            }
            try {
                return write(github, operation, HttpMethod.PATCH, place, payload);
            } catch (IllegalArgumentException anotherServer) {
                throw unreachable(anotherServer);
            } catch (WebClientResponseException answer) {
                if (moved(answer)) throw unreachable(answer);
                throw answer;
            }
        });
    }

    private static boolean moved(WebClientResponseException answer) {
        return answer.getStatusCode().isSameCodeAs(HttpStatus.MOVED_PERMANENTLY);
    }

    private static Refused unreachable(RuntimeException cause) {
        var refused = new Refused("GitHub moved the issue to a place that Hephaestus does not follow.");
        refused.initCause(cause);
        return refused;
    }

    private ResponseEntity<JsonNode> write(
            GitHubCalls.Access github, String operation, HttpMethod method, String uri, Map<String, Object> payload) {
        return github.send(LONGEST, this::allowWrite, operation, method, payload, JsonNode.class, uri);
    }

    private static Optional<ResponseEntity<JsonNode>> find(GitHubCalls.Access github, String uri, Object... variables) {
        try {
            return Optional.of(github.read(LONGEST, JsonNode.class, uri, variables));
        } catch (WebClientResponseException failure) {
            if (ProviderReply.classify(ProviderReply.signalOf(failure), Instant.now())
                    instanceof ProviderReply.NotFound) return Optional.empty();
            throw failure;
        }
    }

    private <T> T in(long installationId, Function<GitHubCalls.Access, T> call) {
        try {
            return call.apply(calls.ofInstallation(installationId));
        } catch (InstallationNotFoundException failure) {
            var refused = unavailable();
            refused.initCause(failure);
            throw refused;
        } catch (Held | Refused decided) {
            throw decided;
        } catch (RuntimeException failure) {
            throw providerFailure(failure, WITHOUT_ANSWER);
        }
    }

    private static Refused unavailable() {
        return new Refused("The frozen GitHub installation is unavailable.");
    }

    private static Limited limited(ProviderReply.ThrottleException limit) {
        return new Limited("GitHub rate limit reached. Retry at " + limit.until() + ".", limit);
    }

    private static RuntimeException refusal(WebClientResponseException response, RuntimeException failure) {
        var signal = ProviderReply.signalOf(response);
        return switch (ProviderReply.classify(signal, Instant.now())) {
            case ProviderReply.Throttled(Instant until) -> {
                var limit = new ProviderReply.ThrottleException(until);
                limit.initCause(failure);
                yield limited(limit);
            }
            case ProviderReply.NotFound(), ProviderReply.Forbidden() -> refused(signal, failure);
            case ProviderReply.Failed failed
            when failed.kind() == ProviderReply.FailureKind.CLIENT -> refused(signal, failure);
            // GitHub can end the App's token early. A REST read then takes a new one, and a later attempt uses it.
            default -> new Unknown("GitHub request outcome is unknown (HTTP " + signal.status() + ").", failure);
        };
    }

    private static Refused refused(ProviderReply.Signal signal, RuntimeException failure) {
        var refused = new Refused("GitHub refused the request (HTTP " + signal.status() + ").");
        refused.initCause(failure);
        return refused;
    }

    JsonNode query(long installationId, String document, Map<String, Object> variables) {
        return data(in(installationId, github -> execute(github.graphQl(LONGEST), document, variables)), false);
    }

    /** As {@link #query}, for a document that asks for {@code nodes}: a node that GitHub does not show is null. */
    JsonNode queryNodes(long installationId, String document, Map<String, Object> variables) {
        return data(in(installationId, github -> execute(github.graphQl(LONGEST), document, variables)), true);
    }

    JsonNode mutate(long installationId, String operation, String document, Map<String, Object> variables) {
        allowWrite(operation);
        return data(
                in(
                        installationId,
                        github -> execute(
                                github.graphQl(LONGEST, mutation -> allowWrite(operation)), document, variables)),
                false);
    }

    private static JsonNode execute(HttpGraphQlClient client, String document, Map<String, Object> variables) {
        var request = client.document(document);
        variables.forEach(request::variable);
        var response = request.execute().block();
        if (response == null) throw incomplete();
        return JSON.valueToTree(response.toMap());
    }

    private static JsonNode data(JsonNode response, boolean allowMissingNodes) {
        JsonNode errors = response.path("errors");
        if (!errors.isMissingNode()) {
            for (JsonNode error : array(errors)) {
                String type = error.path("type").asString("");
                if (allowMissingNodes
                        && type.equals("NOT_FOUND")
                        && error.path("path").path(0).asString("").equals("nodes")) continue;
                if (Set.of("FORBIDDEN", "UNPROCESSABLE", "NOT_FOUND", "GRAPHQL_VALIDATION_FAILED")
                        .contains(type)) {
                    throw new Refused("GitHub refused the GraphQL request (" + type + ").");
                }
                throw new Unknown("GitHub GraphQL request outcome is unknown.", null);
            }
        }
        JsonNode data = response.path("data");
        if (!data.isObject()) throw incomplete();
        return data;
    }

    /**
     * GitHub's link for the next page, but below {@code path}: its own path names the repository that has the name now.
     * {@link GitHubCalls} follows no link to another server.
     */
    static @Nullable String nextPage(HttpHeaders headers, String path) {
        for (String value : headers.getOrEmpty(HttpHeaders.LINK)) {
            var matcher = NEXT_LINK.matcher(value);
            if (matcher.find()) {
                URI link;
                try {
                    link = URI.create(matcher.group(1));
                } catch (IllegalArgumentException unreadable) {
                    throw incomplete(unreadable);
                }
                if (link.getRawQuery() == null) throw incomplete();
                return link.resolve(path + "?" + link.getRawQuery()).toString();
            }
            if (value.contains("rel=\"next\"")) throw incomplete();
        }
        return null;
    }

    static JsonNode body(ResponseEntity<JsonNode> response) {
        JsonNode body = response.getBody();
        if (body == null || body.isNull()) throw incomplete();
        return body;
    }

    static JsonNode array(JsonNode node) {
        if (!node.isArray()) throw incomplete();
        return node;
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isString()) throw incomplete();
        return value.asString();
    }

    static @Nullable String nullableText(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isNull()) return null;
        return text(node, field);
    }

    static long number(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() <= 0) throw incomplete();
        return value.asLong();
    }

    static boolean bool(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isBoolean()) throw incomplete();
        return value.asBoolean();
    }

    static Unknown incomplete() {
        return incomplete(null);
    }

    private static Unknown incomplete(@Nullable Throwable cause) {
        return new Unknown("GitHub returned an incomplete response.", cause);
    }
}
