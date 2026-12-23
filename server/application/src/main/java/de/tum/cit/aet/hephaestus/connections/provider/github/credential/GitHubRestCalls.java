package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubRestApi;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubLimits;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubLimits.Count;
import de.tum.cit.aet.hephaestus.platform.http.WebClientConnectors;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.HttpGraphQlClient;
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

@Component
class GitHubRestCalls implements GitHubCalls {
    /** A list of 100 repositories is larger than the default of 256 KB. */
    private static final int MAX_BUFFER_SIZE = 16 * 1024 * 1024;

    private final GitHubCredentials credentials;
    private final GitHubLimits limits;
    private final ProviderReads reads;
    private final GitHubGraphQlClients graphQl;
    private final WebClient http;
    private final UriBuilderFactory addresses = new DefaultUriBuilderFactory(GitHubRestApi.BASE_URL);

    GitHubRestCalls(
            GitHubCredentials credentials,
            GitHubLimits limits,
            ProviderReads reads,
            GitHubGraphQlClients graphQl,
            WebClient.Builder webClients) {
        this.credentials = credentials;
        this.limits = limits;
        this.reads = reads;
        this.graphQl = graphQl;
        this.http = webClients
                .clientConnector(WebClientConnectors.systemDns())
                .defaultHeaders(GitHubRestApi::setVersion)
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(MAX_BUFFER_SIZE))
                .build();
    }

    @Override
    public Access ofWorkspace(long workspaceId) {
        return access(credentials.ofWorkspace(workspaceId));
    }

    @Override
    public Access ofWorkspace(long workspaceId, ConnectionFencingToken connection) {
        return access(credentials.ofWorkspace(workspaceId, connection));
    }

    @Override
    public Optional<RateLimitSnapshot> limitOf(long workspaceId) {
        return credentials.limitOf(workspaceId).flatMap(limit -> limits.latest(limit, Count.GRAPHQL));
    }

    @Override
    public Access ofInstallation(long installationId) {
        return access(credentials.ofInstallation(installationId));
    }

    @Override
    public Access ofToken(String token) {
        return access(credentials.ofToken(token));
    }

    private Access access(Supplier<GitHubCredential> credential) {
        return new Access() {
            @Override
            public HttpGraphQlClient graphQl(Duration longest) {
                return graphQl.client(longest, credential, null, null);
            }

            @Override
            public HttpGraphQlClient graphQl(Duration longest, ProviderWriteGuard guard) {
                return graphQl.client(longest, credential, guard, null);
            }

            @Override
            public HttpGraphQlClient graphQl(Duration longest, ProviderReply.Exchange answer) {
                return graphQl.client(longest, credential, null, answer);
            }

            @Override
            public <T> ResponseEntity<T> readAs(
                    String accept, Duration longest, Class<T> body, String uri, Object... variables) {
                URI address = address(uri, variables);
                var renewed = new AtomicBoolean();
                return reads.read(longest, () -> {}, left -> {
                    Instant end = Instant.now().plus(left);
                    // Inside the attempt, because GitHub can fail while it makes the token too.
                    var first = usable(credential);
                    try {
                        return exchange(
                                first,
                                Duration.between(Instant.now(), end),
                                body,
                                HttpStatusCode::isError,
                                get(address, accept));
                    } catch (WebClientResponseException.Unauthorized refusal) {
                        // GitHub can end an installation token early. A second refusal is about more than the token.
                        if (first.installationId() == null || !renewed.compareAndSet(false, true)) throw refusal;
                        var next = usable(credential);
                        return exchange(
                                next,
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
                    Object payload,
                    Class<T> body,
                    String uri,
                    Object... variables) {
                var request = http.method(method)
                        .uri(address(uri, variables))
                        .header(HttpHeaders.ACCEPT, GitHubRestApi.JSON)
                        .bodyValue(payload);
                var current = usable(credential);
                guard.requireAllowed(operation);
                return exchange(current, longest, body, status -> !status.is2xxSuccessful(), request);
            }
        };
    }

    private WebClient.RequestHeadersSpec<?> get(URI address, String accept) {
        return http.get().uri(address).header(HttpHeaders.ACCEPT, accept);
    }

    private GitHubCredential usable(Supplier<GitHubCredential> credential) {
        var current = credential.get();
        limits.check(current.limit(), Count.REST);
        return current;
    }

    private <T> ResponseEntity<T> exchange(
            GitHubCredential credential,
            Duration left,
            Class<T> body,
            Predicate<HttpStatusCode> refuses,
            WebClient.RequestHeadersSpec<?> request) {
        Instant askedAt = limits.now();
        try {
            var answer = Objects.requireNonNull(request.headers(headers -> headers.setBearerAuth(credential.token()))
                    .retrieve()
                    .onStatus(refuses, ClientResponse::createException)
                    .toEntity(body)
                    .block(left));
            limits.accepted(credential.limit(), Count.REST, askedAt, answer.getHeaders());
            return answer;
        } catch (WebClientResponseException refusal) {
            var limited = limits.answered(credential.limit(), Count.REST, askedAt, ProviderReply.signalOf(refusal));
            if (limited != null) throw limited;
            if (refusal instanceof WebClientResponseException.Unauthorized) credentials.refused(credential);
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
