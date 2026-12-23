package de.tum.cit.aet.hephaestus.connections.provider.github.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubRestApi;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubLimits;
import de.tum.cit.aet.hephaestus.platform.http.WebClientConnectors;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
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

@Component
@Slf4j
class GitHubRestCalls implements GitHubCalls {
    /** A list of 100 repositories is larger than the default of 256 KB. */
    private static final int MAX_BUFFER_SIZE = 16 * 1024 * 1024;

    private final SourceCredentials connections;
    private final GitHubAppTokenService tokens;
    private final ConnectionProblemRecorder problems;
    private final GitHubLimits limits;
    private final ProviderReads reads;
    private final WebClient http;
    private final UriBuilderFactory addresses = new DefaultUriBuilderFactory(GitHubRestApi.BASE_URL);

    GitHubRestCalls(
            SourceCredentials connections,
            GitHubAppTokenService tokens,
            ConnectionProblemRecorder problems,
            GitHubLimits limits,
            ProviderReads reads,
            WebClient.Builder webClients) {
        this.connections = connections;
        this.tokens = tokens;
        this.problems = problems;
        this.limits = limits;
        this.reads = reads;
        this.http = webClients
                .clientConnector(WebClientConnectors.systemDns())
                .defaultHeaders(GitHubRestApi::setVersion)
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(MAX_BUFFER_SIZE))
                .build();
    }

    /**
     * The credential of one attempt.
     *
     * @param limit the name under which GitHub counts it
     * @param installationId set for a token that this server can mint again
     * @param workspaceId set for the stored token of a connection
     */
    private record Credential(
            String token,
            String limit,
            @Nullable Long installationId,
            @Nullable Long workspaceId) {
        /** Without the token, because this text can reach a log line. */
        @Override
        public String toString() {
            return "Credential[token=***, limit=" + limit + "]";
        }
    }

    @Override
    public Access ofWorkspace(long workspaceId) {
        var began = connections
                .withToken(workspaceId)
                .orElseThrow(() -> new IllegalStateException(
                        "Scope " + workspaceId + " is not active or has no active GitHub connection."))
                .source()
                .fencingToken();
        return access(() -> connections
                .withToken(workspaceId)
                .filter(now -> now.source().connectionId() == began.connectionId()
                        && now.source().fencingToken().lifecycleGeneration() == began.lifecycleGeneration())
                .map(now -> credential(workspaceId, now))
                .orElseThrow(() -> new ConnectionEndedException(workspaceId)));
    }

    @Override
    public Access ofInstallation(long installationId) {
        return access(() -> credential(installationId));
    }

    @Override
    public Access ofToken(String token) {
        var credential = new Credential(token, GitHubLimits.user(token), null, null);
        return access(() -> credential);
    }

    private Credential credential(long installationId) {
        return new Credential(
                tokens.installationToken(installationId),
                GitHubLimits.installation(installationId),
                installationId,
                null);
    }

    private Credential credential(long workspaceId, SourceAccess access) {
        var source = access.source();
        if (source.kind() != IntegrationKind.GITHUB) throw new IllegalStateException("Expected a GitHub connection");
        if (source.authMode() == AuthMode.INSTALLATION_APP) {
            Long installationId = source.installationId();
            if (installationId == null) {
                throw new IllegalStateException("Connection " + source.connectionId() + " has no installation ID.");
            }
            return credential(installationId);
        }
        if (access.bearer() == null || access.bearer().token().isBlank()) {
            throw new IllegalStateException(
                    "Connection " + source.connectionId() + " uses a personal access token but none is stored.");
        }
        String token = access.bearer().token();
        return new Credential(token, GitHubLimits.user(token), null, workspaceId);
    }

    private Access access(Supplier<Credential> credentials) {
        return new Access() {
            @Override
            public <T> ResponseEntity<T> readAs(
                    String accept, Duration longest, Class<T> body, String uri, Object... variables) {
                URI address = address(uri, variables);
                var renewed = new AtomicBoolean();
                return reads.read(longest, () -> {}, left -> {
                    Instant end = Instant.now().plus(left);
                    // Inside the attempt, because GitHub can fail while it makes the token too.
                    var credential = usable(credentials);
                    try {
                        return exchange(
                                credential,
                                Duration.between(Instant.now(), end),
                                body,
                                HttpStatusCode::isError,
                                get(address, accept));
                    } catch (WebClientResponseException.Unauthorized refusal) {
                        // GitHub can end an installation token early. A second refusal is about more than the token.
                        if (credential.installationId() == null || !renewed.compareAndSet(false, true)) throw refusal;
                        var next = usable(credentials);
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
                var credential = usable(credentials);
                guard.requireAllowed(operation);
                return exchange(credential, longest, body, status -> !status.is2xxSuccessful(), request);
            }
        };
    }

    private WebClient.RequestHeadersSpec<?> get(URI address, String accept) {
        return http.get().uri(address).header(HttpHeaders.ACCEPT, accept);
    }

    private Credential usable(Supplier<Credential> credentials) {
        var credential = credentials.get();
        limits.checkRest(credential.limit());
        return credential;
    }

    private <T> ResponseEntity<T> exchange(
            Credential credential,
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
            limits.answered(credential.limit(), askedAt, answer.getHeaders());
            return answer;
        } catch (WebClientResponseException refusal) {
            var limited = limits.limited(credential.limit(), askedAt, refusal);
            if (limited != null) throw limited;
            if (refusal instanceof WebClientResponseException.Unauthorized) refused(credential);
            throw refusal;
        }
    }

    private void refused(Credential credential) {
        if (credential.installationId() != null) {
            log.warn("GitHub refused the token of an installation: installationId={}", credential.installationId());
            tokens.dropToken(credential.installationId(), credential.token());
        } else if (credential.workspaceId() != null) {
            try {
                problems.observeCredential(IntegrationKind.GITHUB, credential.workspaceId(), credential.token(), true);
            } catch (RuntimeException failure) {
                // The caller must see GitHub's refusal, not that this server could not write it down.
                log.warn(
                        "Could not record GitHub credential refusal: workspaceId={}",
                        credential.workspaceId(),
                        failure);
            }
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
