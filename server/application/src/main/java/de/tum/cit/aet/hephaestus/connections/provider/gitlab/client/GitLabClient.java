package de.tum.cit.aet.hephaestus.connections.provider.gitlab.client;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.calls.GraphQlMutations;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.graphql.support.DocumentSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@Slf4j
class GitLabClient implements GitLabCalls {
    /** A page of 100 notes, or one item with a long description, can exceed the default limit of 256 KB. */
    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

    private final SourceCredentials connections;
    private final ConnectionProblemRecorder problems;
    private final ScmServerEndpointPolicy endpoints;
    private final GitLabLimits limits;
    private final ProviderReads reads;
    private final WebClient http;
    private final GitLabGraphQl graphQl;

    GitLabClient(
            SourceCredentials connections,
            ConnectionProblemRecorder problems,
            ScmServerEndpointPolicy endpoints,
            GitLabLimits limits,
            ProviderReads reads,
            GraphQlMutations mutations,
            MeterRegistry meters,
            GitLabWebClients webClients) {
        this.connections = connections;
        this.problems = problems;
        this.endpoints = endpoints;
        this.limits = limits;
        this.reads = reads;
        this.http = webClients
                .builder()
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(MAX_RESPONSE_BYTES))
                .build();
        this.graphQl = new GitLabGraphQl(
                http, limits, reads, mutations, meters.counter(GitLabConnectionMetricNames.LIMITS), this::observe);
    }

    @Override
    public Access ofWorkspace(long workspaceId) {
        var began = active(workspaceId)
                .orElseThrow(
                        () -> new IllegalStateException("Scope " + workspaceId + " has no active GitLab connection."));
        var fence = began.source().fencingToken();
        // Before the first call, so that a loop over many items does not find it out for each one.
        stored(workspaceId, began);
        return access(
                GitLabCalls.serverUrlOf(began.source().serverUrl()),
                () -> active(workspaceId)
                        .filter(now -> now.source().connectionId() == fence.connectionId()
                                && now.source().fencingToken().lifecycleGeneration() == fence.lifecycleGeneration())
                        .map(now -> stored(workspaceId, now))
                        .orElseThrow(() -> new ConnectionEndedException(workspaceId)));
    }

    @Override
    public Access ofToken(String serverUrl, String token) {
        endpoints.validate(serverUrl);
        var credential = new GitLabCredential(GitLabCalls.serverUrlOf(serverUrl), token, null);
        return access(credential.serverUrl(), () -> credential);
    }

    @Override
    public Access withoutToken(String serverUrl) {
        var credential = new GitLabCredential(GitLabCalls.serverUrlOf(serverUrl), null, null);
        return access(credential.serverUrl(), () -> credential);
    }

    @Override
    public Optional<RateLimitSnapshot> limitOf(long workspaceId) {
        try {
            return active(workspaceId)
                    .map(now -> stored(workspaceId, now))
                    .flatMap(credential -> limits.of(credential.serverUrl(), credential.token()));
        } catch (IllegalStateException | CredentialUnreadableException | MissingCredentialKeyException unusable) {
            // A connection without a usable token asks GitLab nothing, so it has no limit.
            return Optional.empty();
        }
    }

    private Optional<SourceAccess> active(long workspaceId) {
        return connections.withToken(workspaceId).filter(read -> read.source().kind() == IntegrationKind.GITLAB);
    }

    private static GitLabCredential stored(long workspaceId, SourceAccess access) {
        var bearer = access.bearer();
        if (bearer == null || bearer.token().isBlank()) {
            throw new IllegalStateException("The GitLab connection of scope " + workspaceId + " has no stored token.");
        }
        return new GitLabCredential(
                GitLabCalls.serverUrlOf(access.source().serverUrl()),
                bearer.token(),
                new GitLabCredential.Holder(workspaceId, access.source().fencingToken()));
    }

    private Access access(String serverUrl, Supplier<GitLabCredential> credentials) {
        return new Access() {
            @Override
            public String serverUrl() {
                return serverUrl;
            }

            @Override
            public <T> ResponseEntity<T> read(
                    Duration longest, ParameterizedTypeReference<T> body, String uri, Object... variables) {
                var current = new AtomicReference<@Nullable GitLabCredential>();
                return reads.read(
                        longest,
                        () -> {
                            var credential = credentials.get();
                            limits.check(names(credential, HttpMethod.GET, uri));
                            current.set(credential);
                        },
                        left -> {
                            var credential = Objects.requireNonNull(current.get());
                            return exchange(
                                    credential,
                                    names(credential, HttpMethod.GET, uri),
                                    left,
                                    body,
                                    http.get().uri(address(credential, uri), variables));
                        });
            }

            @Override
            public void checkLimit(HttpMethod method, String uri) {
                limits.check(names(credentials.get(), method, uri));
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
                var credential = credentials.get();
                var names = names(credential, method, uri);
                limits.check(names);
                var request = http.method(method).uri(address(credential, uri), variables);
                if (payload != null) request.bodyValue(payload);
                guard.requireAllowed(operation);
                return exchange(credential, names, longest, ParameterizedTypeReference.forType(body), request);
            }

            @Override
            public HttpGraphQlClient graphQl(Duration longest, DocumentSource documents) {
                return graphQl.client(credentials, longest, documents, null);
            }

            @Override
            public HttpGraphQlClient graphQl(Duration longest, DocumentSource documents, ProviderWriteGuard guard) {
                return graphQl.client(credentials, longest, documents, guard);
            }
        };
    }

    private <T> ResponseEntity<T> exchange(
            GitLabCredential credential,
            GitLabLimits.Names names,
            Duration left,
            ParameterizedTypeReference<T> body,
            WebClient.RequestHeadersSpec<?> request) {
        Instant askedAt = limits.now();
        try {
            var answer = Objects.requireNonNull(request.headers(headers -> {
                        if (credential.token() != null) headers.setBearerAuth(credential.token());
                    })
                    .retrieve()
                    .toEntity(body)
                    .block(left));
            limits.answered(names, askedAt, answer.getHeaders());
            if (answer.getStatusCode().is2xxSuccessful()) observe(credential, askedAt, false);
            return answer;
        } catch (WebClientResponseException refusal) {
            var limited = limits.limited(names, askedAt, refusal);
            if (limited != null) throw limited;
            if (refusal instanceof WebClientResponseException.Unauthorized) observe(credential, askedAt, true);
            throw refusal;
        }
    }

    private static String address(GitLabCredential credential, String uri) {
        return credential.serverUrl() + "/api/v4" + uri;
    }

    private static GitLabLimits.Names names(GitLabCredential credential, HttpMethod method, String uri) {
        return GitLabLimits.names(credential.serverUrl(), credential.token(), method.name(), uri);
    }

    private void observe(GitLabCredential credential, Instant askedAt, boolean refused) {
        var holder = credential.holder();
        if (holder == null) return;
        try {
            problems.observeCredential(holder.workspaceId(), holder.fencingToken(), askedAt, refused);
        } catch (RuntimeException failure) {
            // The caller must see GitLab's answer, not that this server could not write it down.
            log.warn("Could not record GitLab credential health: workspaceId={}", holder.workspaceId(), failure);
        }
    }
}
