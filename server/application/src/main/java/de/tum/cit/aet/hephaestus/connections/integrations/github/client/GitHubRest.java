package de.tum.cit.aet.hephaestus.connections.integrations.github.client;

import de.tum.cit.aet.hephaestus.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRestApi;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubLimits.Count;
import de.tum.cit.aet.hephaestus.platform.http.WebClientConnectors;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.util.DefaultUriBuilderFactory;
import org.springframework.web.util.UriBuilderFactory;

/** GitHub's REST API with the limits and the repeats, for whatever credential the caller has. */
@Component
class GitHubRest {
    /** A list of 100 repositories is larger than the default of 256 KB. */
    private static final int MAX_BUFFER_SIZE = 16 * 1024 * 1024;

    private final GitHubLimits limits;
    private final ProviderReads reads;
    private final WebClient http;
    private final UriBuilderFactory addresses = new DefaultUriBuilderFactory(GitHubRestApi.BASE_URL);

    GitHubRest(GitHubLimits limits, ProviderReads reads, WebClient.Builder webClients) {
        this.limits = limits;
        this.reads = reads;
        this.http = webClients
                .clientConnector(WebClientConnectors.systemDns())
                .defaultHeaders(GitHubRestApi::setVersion)
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(MAX_BUFFER_SIZE))
                .build();
    }

    /**
     * @param credential asked before each attempt, with the time that is left for it
     * @param refused gets a credential that GitHub refused itself, before the caller sees the refusal
     */
    Calls as(Function<Duration, GitHubCredential> credential, Consumer<GitHubCredential> refused) {
        return new Calls(credential, refused);
    }

    <T> ResponseEntity<T> readPublicAccount(Duration longest, Class<T> body, long accountId) {
        URI address = address("/user/{id}", accountId);
        String limit = GitHubLimits.unauthenticated();
        return reads.read(
                "GitHub REST",
                longest,
                () -> limits.check(limit, Count.REST),
                left -> exchange(limit, left, body, HttpStatusCode::isError, get(address, GitHubRestApi.JSON)));
    }

    final class Calls implements GitHubCalls.Rest {
        private final Function<Duration, GitHubCredential> credential;
        private final Consumer<GitHubCredential> refused;

        private Calls(Function<Duration, GitHubCredential> credential, Consumer<GitHubCredential> refused) {
            this.credential = credential;
            this.refused = refused;
        }

        @Override
        public <T> ResponseEntity<T> readAs(
                String accept, Duration longest, Class<T> body, String uri, Object... variables) {
            URI address = address(uri, variables);
            var renewed = new AtomicBoolean();
            return reads.read("GitHub REST", longest, () -> {}, left -> {
                Instant end = Instant.now().plus(left);
                // Inside the attempt, because GitHub can fail while it makes the token too.
                var first = usable(credential, left);
                try {
                    return exchange(
                            first,
                            refused,
                            Duration.between(Instant.now(), end),
                            body,
                            HttpStatusCode::isError,
                            get(address, accept));
                } catch (WebClientResponseException.Unauthorized refusal) {
                    // GitHub can end an installation token early. A second refusal is about more than the token.
                    if (first.installationId() == null || !renewed.compareAndSet(false, true)) throw refusal;
                    var next = usable(credential, Duration.between(Instant.now(), end));
                    return exchange(
                            next,
                            refused,
                            Duration.between(Instant.now(), end),
                            body,
                            HttpStatusCode::isError,
                            get(address, accept));
                }
            });
        }

        @Override
        public <T> ResponseEntity<T> send(
                Duration longest,
                ProviderWriteGuard guard,
                String operation,
                HttpMethod method,
                @Nullable Object payload,
                Class<T> body,
                String uri,
                Object... variables) {
            var request =
                    http.method(method).uri(address(uri, variables)).header(HttpHeaders.ACCEPT, GitHubRestApi.JSON);
            if (payload != null) request.bodyValue(payload);
            var current = usable(credential, longest);
            guard.requireAllowed(operation);
            return exchange(current, refused, longest, body, status -> !status.is2xxSuccessful(), request);
        }
    }

    private WebClient.RequestHeadersSpec<?> get(URI address, String accept) {
        return http.get().uri(address).header(HttpHeaders.ACCEPT, accept);
    }

    private GitHubCredential usable(Function<Duration, GitHubCredential> credential, Duration left) {
        var current = credential.apply(left);
        limits.check(current.limit(), Count.REST);
        return current;
    }

    private <T> ResponseEntity<T> exchange(
            GitHubCredential credential,
            Consumer<GitHubCredential> refused,
            Duration left,
            Class<T> body,
            Predicate<HttpStatusCode> refuses,
            WebClient.RequestHeadersSpec<?> request) {
        request.headers(headers -> headers.setBearerAuth(credential.token()));
        try {
            return exchange(credential.limit(), left, body, refuses, request);
        } catch (WebClientResponseException.Unauthorized refusal) {
            refused.accept(credential);
            throw refusal;
        }
    }

    private <T> ResponseEntity<T> exchange(
            String limit,
            Duration left,
            Class<T> body,
            Predicate<HttpStatusCode> refuses,
            WebClient.RequestHeadersSpec<?> request) {
        Instant askedAt = limits.now();
        try {
            var answer = Objects.requireNonNull(request.retrieve()
                    .onStatus(refuses, ClientResponse::createException)
                    .toEntity(body)
                    .block(left));
            limits.accepted(limit, Count.REST, askedAt, answer.getHeaders());
            return answer;
        } catch (WebClientResponseException refusal) {
            var limited = limits.answered(limit, Count.REST, askedAt, ProviderReply.signalOf(refusal));
            if (limited != null) throw limited;
            throw refusal;
        }
    }

    /** A link for the next page comes from an answer. It must not carry the token to another server. */
    private URI address(String uri, Object... variables) {
        if (uri.startsWith("/")) return addresses.expand(uri, variables);
        // GitHub has encoded its own link. A second encoding would change the cursor in it.
        if (uri.startsWith(GitHubRestApi.BASE_URL + "/")) return URI.create(uri);
        throw new IllegalArgumentException("The address is not below GitHub's API");
    }
}
