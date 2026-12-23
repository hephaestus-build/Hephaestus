package de.tum.cit.aet.hephaestus.connections.provider.gitlab.client;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@Slf4j
class GitLabRestCalls implements GitLabCalls {
    /** A page of 100 notes, or one item with a long description, can exceed the default limit of 256 KB. */
    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

    private final SourceCredentials connections;
    private final ConnectionProblemRecorder problems;
    private final ScmServerEndpointPolicy endpoints;
    private final GitLabLimits limits;
    private final ProviderReads reads;
    private final WebClient http;

    GitLabRestCalls(
            SourceCredentials connections,
            ConnectionProblemRecorder problems,
            ScmServerEndpointPolicy endpoints,
            GitLabLimits limits,
            ProviderReads reads,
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
    }

    /**
     * The server and the credential of one attempt, from one read of the connection, so a token goes only to the server
     * that it was stored with.
     *
     * @param holder the connection that stores the token, or null if none does
     */
    private record Credential(
            String serverUrl,
            @Nullable String token,
            @Nullable Holder holder) {
        record Holder(long workspaceId, ConnectionFencingToken fencingToken) {}

        /** Excludes the token, so that no log can show it. */
        @Override
        public String toString() {
            return "Credential[serverUrl=" + serverUrl + ", holder=" + holder + "]";
        }
    }

    @Override
    public Access ofWorkspace(long workspaceId) {
        var began = active(workspaceId)
                .orElseThrow(
                        () -> new IllegalStateException("Scope " + workspaceId + " has no active GitLab connection."));
        var fence = began.source().fencingToken();
        // Before the first call, so that a loop over many items does not find it out for each one.
        stored(workspaceId, began);
        return access(() -> active(workspaceId)
                .filter(now -> now.source().connectionId() == fence.connectionId()
                        && now.source().fencingToken().lifecycleGeneration() == fence.lifecycleGeneration())
                .map(now -> stored(workspaceId, now))
                .orElseThrow(() -> new ConnectionEndedException(workspaceId)));
    }

    @Override
    public Access ofToken(String serverUrl, String token) {
        endpoints.validate(serverUrl);
        var credential = new Credential(GitLabWebClients.serverUrlOf(serverUrl), token, null);
        return access(() -> credential);
    }

    @Override
    public Access withoutToken(String serverUrl) {
        var credential = new Credential(GitLabWebClients.serverUrlOf(serverUrl), null, null);
        return access(() -> credential);
    }

    private Optional<SourceAccess> active(long workspaceId) {
        return connections.withToken(workspaceId).filter(read -> read.source().kind() == IntegrationKind.GITLAB);
    }

    private static Credential stored(long workspaceId, SourceAccess access) {
        var bearer = access.bearer();
        if (bearer == null || bearer.token().isBlank()) {
            throw new IllegalStateException("The GitLab connection of scope " + workspaceId + " has no stored token.");
        }
        return new Credential(
                GitLabWebClients.serverUrlOf(access.source().serverUrl()),
                bearer.token(),
                new Credential.Holder(workspaceId, access.source().fencingToken()));
    }

    private Access access(Supplier<Credential> credentials) {
        return new Access() {
            @Override
            public <T> ResponseEntity<T> read(
                    Duration longest, ParameterizedTypeReference<T> body, String uri, Object... variables) {
                var current = new AtomicReference<@Nullable Credential>();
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
        };
    }

    private <T> ResponseEntity<T> exchange(
            Credential credential,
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

    private static String address(Credential credential, String uri) {
        return credential.serverUrl() + "/api/v4" + uri;
    }

    private static GitLabLimits.Names names(Credential credential, HttpMethod method, String uri) {
        return GitLabLimits.names(credential.serverUrl(), credential.token(), method.name(), uri);
    }

    private void observe(Credential credential, Instant askedAt, boolean refused) {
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
