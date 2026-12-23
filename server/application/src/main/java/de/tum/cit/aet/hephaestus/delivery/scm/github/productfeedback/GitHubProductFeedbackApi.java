package de.tum.cit.aet.hephaestus.delivery.scm.github.productfeedback;

import de.tum.cit.aet.hephaestus.connections.provider.InstallationSuspensionTracker;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.AppInstallations;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubRestApi;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues.Held;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues.Limited;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues.Refused;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues.Unknown;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.databind.JsonNode;

/**
 * The GitHub App's REST and GraphQL transport for {@link GitHubProductFeedbackIssues}, and the readers that refuse an
 * incomplete answer.
 */
@OutboundEgressGateway
final class GitHubProductFeedbackApi {

    private static final Pattern ISSUE = Pattern.compile(
            Pattern.quote(GitHubRestApi.BASE_URL) + "/(repositories/[0-9]+|repos/[\\w.-]+/[\\w.-]+)/issues/[0-9]+");
    private static final Pattern NEXT_LINK = Pattern.compile("<([^>]+)>;\\s*rel=\"next\"");

    private static final Duration LONGEST = Duration.ofSeconds(20);
    private static final String WITHOUT_ANSWER =
            "GitHub request outcome is unknown after a transport or response error.";

    private final GitHubCalls calls;
    private final GitHubInstallationTokens tokens;
    private final InstallationSuspensionTracker suspensions;
    private final AppInstallations installations;
    private final OutboundEgressGuard egress;
    private final RestClient graphQl;

    GitHubProductFeedbackApi(
            GitHubCalls calls,
            GitHubInstallationTokens tokens,
            InstallationSuspensionTracker suspensions,
            AppInstallations installations,
            OutboundEgressGuard egress,
            RestClient.Builder restClients,
            String apiBaseUrl) {
        this.calls = calls;
        this.tokens = tokens;
        this.suspensions = suspensions;
        this.installations = installations;
        this.egress = egress;
        this.graphQl = restClients
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk()
                        .build(HttpClientSettings.defaults()
                                .withTimeouts(Duration.ofSeconds(10), LONGEST)
                                .withRedirects(HttpRedirects.DONT_FOLLOW)))
                .baseUrl(apiBaseUrl)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeaders(GitHubRestApi::setVersion)
                .build();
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
            if (cause instanceof ProviderReply.ThrottleException limit) return limited(limit);
            if (cause instanceof WebClientResponseException response) {
                return httpFailure(response.getStatusCode().value(), response.getHeaders(), failure);
            }
        }
        return new Unknown(withoutAnswer, failure);
    }

    /** Silent Mode holds every write before it reaches GitHub; the caller waits without spending an attempt. */
    void allowWrite(String operation) {
        if (!egress.deliveryAllowed(operation)) throw new Held("Silent Mode holds product feedback writes.");
    }

    String installationToken(long installationId) {
        return in(installationId, github -> tokens.installationToken(installationId));
    }

    /** Empty when the App cannot reach the installation, and when the installation has no such resource. */
    Optional<JsonNode> getIfReachable(long installationId, String uri, Object... variables) {
        if (suspensions.isInstallationMarkedSuspended(installationId)) return Optional.empty();
        Optional<ResponseEntity<JsonNode>> response;
        try {
            response = find(calls.ofInstallation(installationId), uri, variables);
        } catch (InstallationNotFoundException failure) {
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
     * changes nothing. It goes on once, and only to an issue of GitHub's API, so the token reaches no other server.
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
            } catch (WebClientResponseException answer) {
                if (moved(answer)) throw unreachable(answer);
                throw answer;
            }
        });
    }

    private static boolean moved(WebClientResponseException answer) {
        return answer.getStatusCode().isSameCodeAs(HttpStatus.MOVED_PERMANENTLY);
    }

    private static Refused unreachable(WebClientResponseException redirect) {
        var refused = new Refused("GitHub moved the issue to a place that Hephaestus does not follow.");
        refused.initCause(redirect);
        return refused;
    }

    private ResponseEntity<JsonNode> write(
            GitHubCalls.Access github, String operation, HttpMethod method, String uri, Map<String, Object> payload) {
        return github.send(LONGEST, this::allowWrite, operation, method, payload, JsonNode.class, uri);
    }

    private static Optional<ResponseEntity<JsonNode>> find(GitHubCalls.Access github, String uri, Object... variables) {
        try {
            return Optional.of(github.read(LONGEST, JsonNode.class, uri, variables));
        } catch (WebClientResponseException.NotFound failure) {
            return Optional.empty();
        }
    }

    private <T> T in(long installationId, Function<GitHubCalls.Access, T> call) {
        if (suspensions.isInstallationMarkedSuspended(installationId)) throw unavailable();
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

    private ResponseEntity<JsonNode> postGraphQl(String token, Map<String, Object> payload) {
        try {
            return graphQl.post()
                    .uri("/graphql")
                    .headers(headers -> headers.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .exchange((outgoing, response) -> {
                        int status = response.getStatusCode().value();
                        HttpHeaders headers = response.getHeaders();
                        if (status < 200 || status >= 300) throw httpFailure(status, headers, null);
                        return ResponseEntity.status(status).headers(headers).body(response.bodyTo(JsonNode.class));
                    });
        } catch (RestClientException failure) {
            throw new Unknown(WITHOUT_ANSWER, failure);
        }
    }

    private static Limited limited(ProviderReply.ThrottleException limit) {
        return new Limited("GitHub rate limit reached. Retry at " + limit.until() + ".", limit);
    }

    private static RuntimeException httpFailure(int status, HttpHeaders headers, @Nullable Throwable cause) {
        if (status == 429
                || (status == 403
                        && (headers.containsHeader(HttpHeaders.RETRY_AFTER)
                                || "0".equals(headers.getFirst("x-ratelimit-remaining"))))) {
            var limit = new ProviderReply.ThrottleException(retryAt(headers));
            if (cause != null) limit.initCause(cause);
            return limited(limit);
        }
        // GitHub can end the App's token early. A REST read then takes a new one, and a later attempt uses it.
        if (status >= 400 && status < 500 && status != 401) {
            var refused = new Refused("GitHub refused the request (HTTP " + status + ").");
            if (cause != null) refused.initCause(cause);
            return refused;
        }
        return new Unknown("GitHub request outcome is unknown (HTTP " + status + ").", cause);
    }

    JsonNode graphQl(String token, String query, Map<String, Object> variables, boolean allowMissingNodes) {
        var httpResponse = postGraphQl(token, Map.of("query", query, "variables", variables));
        JsonNode response = body(httpResponse);
        JsonNode errors = response.path("errors");
        if (!errors.isMissingNode()) {
            for (JsonNode error : array(errors)) {
                String type = error.path("type").asString("");
                if (type.equals("RATE_LIMITED")) throw httpFailure(429, httpResponse.getHeaders(), null);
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
     */
    static @Nullable String nextPage(HttpHeaders headers, String path) {
        for (String link : headers.getOrEmpty(HttpHeaders.LINK)) {
            var matcher = NEXT_LINK.matcher(link);
            if (matcher.find()) {
                if (!matcher.group(1).startsWith(GitHubRestApi.BASE_URL + "/")) {
                    throw new Unknown("GitHub returned a pagination link outside its API.", null);
                }
                int query = matcher.group(1).indexOf('?');
                if (query < 0) throw incomplete();
                return GitHubRestApi.BASE_URL + path + matcher.group(1).substring(query);
            }
            if (link.contains("rel=\"next\"")) throw incomplete();
        }
        return null;
    }

    private static Instant retryAt(HttpHeaders headers) {
        Instant now = Instant.now();
        String retryAfter = headers.getFirst(HttpHeaders.RETRY_AFTER);
        String reset = headers.getFirst("x-ratelimit-reset");
        try {
            if (retryAfter != null) {
                try {
                    return now.plusSeconds(Math.max(0, Long.parseLong(retryAfter)));
                } catch (NumberFormatException ignored) {
                    return ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME)
                            .toInstant();
                }
            }
            if (reset != null) return Instant.ofEpochSecond(Long.parseLong(reset));
        } catch (DateTimeException | NumberFormatException | ArithmeticException ignored) {
            // A malformed header must not turn a rate limit into a permanent refusal.
        }
        return now.plusSeconds(60);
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
        return new Unknown("GitHub returned an incomplete response.", null);
    }
}
