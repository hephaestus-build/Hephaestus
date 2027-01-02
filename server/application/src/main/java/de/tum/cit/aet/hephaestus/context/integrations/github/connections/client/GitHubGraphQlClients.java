package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.GraphQlMutations;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubGraphQlModel;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRestApi;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubLimits.Count;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import io.netty.resolver.DefaultAddressResolverGroup;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.GraphQlClientInterceptor.Chain;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.http.codec.json.JacksonJsonDecoder;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.client.HttpClientRequest;
import reactor.netty.resources.ConnectionProvider;

/** GitHub's GraphQL API behind the same credentials, limits and repeats as its REST API. */
@Component
class GitHubGraphQlClients {
    /** A page of pull requests with their reviews is larger than the default of 256 KB. */
    private static final int MAX_BUFFER_SIZE = 16 * 1024 * 1024;

    /** One attempt on its way: the token and the time that it has, and what the transport sees of the answer. */
    private record Attempt(String token, Duration left, Consumer<ProviderReply.Exchange> seen) {
        /** Without the token, because this text can reach a log line. */
        @Override
        public String toString() {
            return "Attempt[token=***]";
        }
    }

    private final GitHubCredentials credentials;
    private final GitHubLimits limits;
    private final ProviderReads reads;
    private final GraphQlMutations mutations;
    private final HttpGraphQlClient http;

    GitHubGraphQlClients(
            GitHubCredentials credentials,
            GitHubLimits limits,
            ProviderReads reads,
            GraphQlMutations mutations,
            GitHubGraphQlModel model,
            WebClient.Builder webClients) {
        this.credentials = credentials;
        this.limits = limits;
        this.reads = reads;
        this.mutations = mutations;
        // The limit of the default codecs does not hold for an own decoder, which keeps its 256 KB.
        var decoder = new JacksonJsonDecoder(model.mapper());
        decoder.setMaxInMemorySize(MAX_BUFFER_SIZE);
        this.http = HttpGraphQlClient.builder(webClients
                        .clientConnector(new ReactorClientHttpConnector(connections()))
                        .baseUrl(GitHubRestApi.BASE_URL + "/graphql")
                        .defaultHeaders(GitHubRestApi::setVersion)
                        .codecs(codecs -> {
                            codecs.defaultCodecs().maxInMemorySize(MAX_BUFFER_SIZE);
                            codecs.customCodecs().register(new JacksonJsonEncoder(model.mapper()));
                            codecs.customCodecs().register(decoder);
                        })
                        // The first one, so that every other filter sees the request as it leaves.
                        .filters(filters -> filters.addFirst(attempt()))
                        .build())
                .documentSource(model.documents())
                .build();
    }

    private static HttpClient connections() {
        // GitHub closes a connection after about 60 seconds without a request. A connection that it closes during an
        // answer loses the answer, so an old one is not used again.
        var pool = ConnectionProvider.builder("github-graphql")
                .maxConnections(50)
                .maxIdleTime(Duration.ofSeconds(20))
                .maxLifeTime(Duration.ofMinutes(3))
                .pendingAcquireTimeout(Duration.ofSeconds(60))
                .evictInBackground(Duration.ofSeconds(60))
                .lifo()
                .build();
        return HttpClient.create(pool).resolver(DefaultAddressResolverGroup.INSTANCE);
    }

    /** Fails for a request without an attempt, so that none leaves without a credential. */
    private static ExchangeFilterFunction attempt() {
        return (request, next) -> Mono.deferContextual(context -> {
            Attempt attempt = context.get(Attempt.class);
            var withToken = ClientRequest.from(request)
                    .headers(headers -> headers.setBearerAuth(attempt.token()))
                    // The caller knows how long its call may take, so the transport has no time of its own.
                    .httpRequest(sent -> {
                        HttpClientRequest onTheWire = sent.getNativeRequest();
                        onTheWire.responseTimeout(attempt.left());
                    })
                    .build();
            return next.exchange(withToken)
                    .doOnNext(response -> attempt.seen()
                            .accept(new ProviderReply.Exchange(
                                    response.statusCode().value(),
                                    ProviderReply.headersOf(response.headers().asHttpHeaders()))));
        });
    }

    @Bean
    GrantedGitHubContent grantedGitHubContent(
            GitHubGraphQlModel model,
            @Value("${hephaestus.integration.github.sync.graphql-timeout:30s}") @DurationUnit(ChronoUnit.SECONDS)
                    Duration timeout,
            @Value("${hephaestus.integration.github.sync.extended-graphql-timeout:60s}")
                    @DurationUnit(ChronoUnit.SECONDS)
                    Duration extended) {
        return new GrantedGitHubContent(model, this, credentials, limits, timeout, extended);
    }

    /** The quota key stays in Connections. It belongs to the credential of this read. */
    record Bound(HttpGraphQlClient client, String limit) {}

    /**
     * @param guard asked before each mutation leaves, or null for a client that only reads
     * @param given gets what the transport sees of each answer for a caller that decides about a limit itself, or null
     */
    Bound bound(
            Duration longest,
            Function<Duration, GitHubCredential> credential,
            @Nullable ProviderWriteGuard guard,
            @Nullable Consumer<ProviderReply.Exchange> given) {
        // A writer calls after its last check, so it cannot wait for the token.
        var first = guard == null
                ? reads.read("GitHub token", longest, () -> {}, credential)
                : Objects.requireNonNull(credential.apply(longest));
        var client = http.mutate()
                .interceptor(new GraphQlClientInterceptor() {
                    @Override
                    public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
                        String mutation = mutations.nameOf(request);
                        return mutation == null
                                ? read(longest, credential, given, request, chain)
                                : write(longest, credential, guard, "scm.graphql." + mutation, request, chain);
                    }
                })
                .build();
        return new Bound(client, first.limit());
    }

    private Mono<ClientGraphQlResponse> read(
            Duration longest,
            Function<Duration, GitHubCredential> credential,
            @Nullable Consumer<ProviderReply.Exchange> given,
            ClientGraphQlRequest request,
            Chain chain) {
        return Mono.defer(() -> {
            var renewed = new AtomicBoolean();
            return reads.readAsync("GitHub GraphQL", longest, left -> {
                Instant end = Instant.now().plus(left);
                var first = usable(credential, left);
                var again = OrganizationJobs.captureSupplier(() -> {
                    var rest = Duration.between(Instant.now(), end);
                    return exchange(usable(credential, rest), rest, given, request, chain);
                });
                return exchange(first, left, given, request, chain).onErrorResume(failure -> {
                    // GitHub can end an installation token early. A second refusal is about more than the token.
                    if (!isUnauthorized(failure)
                            || first.installationId() == null
                            || !renewed.compareAndSet(false, true)) {
                        return Mono.error(failure);
                    }
                    return Mono.defer(again).subscribeOn(Schedulers.boundedElastic());
                });
            });
        });
    }

    /** Sends the mutation once. After an outage it may have arrived, so only its writer can read GitHub and decide. */
    private Mono<ClientGraphQlResponse> write(
            Duration longest,
            Function<Duration, GitHubCredential> credential,
            @Nullable ProviderWriteGuard guard,
            String operation,
            ClientGraphQlRequest request,
            Chain chain) {
        return Mono.defer(() -> {
            if (guard == null) throw new IllegalStateException("The client may only read: operation=" + operation);
            var current = usable(credential, longest);
            guard.requireAllowed(operation);
            return exchange(current, longest, null, request, chain).timeout(longest);
        });
    }

    private GitHubCredential usable(Function<Duration, GitHubCredential> credential, Duration left) {
        var current = credential.apply(left);
        limits.check(current.limit(), Count.GRAPHQL);
        return current;
    }

    private Mono<ClientGraphQlResponse> exchange(
            GitHubCredential credential,
            Duration left,
            @Nullable Consumer<ProviderReply.Exchange> given,
            ClientGraphQlRequest request,
            Chain chain) {
        var answer = new AtomicReference<ProviderReply.@Nullable Exchange>();
        Consumer<ProviderReply.Exchange> seen = given == null ? answer::set : given.andThen(answer::set);
        Instant askedAt = limits.now();
        // The answer arrives on a thread without an organization.
        Runnable refused = OrganizationJobs.capture(() -> credentials.refused(credential));
        return chain.next(request)
                .contextWrite(context -> context.put(Attempt.class, new Attempt(credential.token(), left, seen)))
                .onErrorResume(failure -> {
                    var refusal = ProviderReply.refusalOf(failure);
                    if (refusal == null) return Mono.error(failure);
                    var limited = limits.answered(
                            credential.limit(), Count.GRAPHQL, askedAt, ProviderReply.signalOf(refusal));
                    if (limited != null) return Mono.error(limited);
                    if (!isUnauthorized(failure)) return Mono.error(failure);
                    return Mono.fromRunnable(refused)
                            .subscribeOn(Schedulers.boundedElastic())
                            .then(Mono.error(failure));
                })
                .<ClientGraphQlResponse>handle((response, sink) -> {
                    var signal = ProviderReply.graphQlSignal(response, answer.get(), error -> false);
                    var limited = limits.answered(credential.limit(), Count.GRAPHQL, askedAt, signal);
                    // With a value the mutation has written, and after an error that is no refusal it may have. Then
                    // its writer gets the answer, because a limit says that nothing was written.
                    boolean decided = given != null
                            || (mutations.nameOf(request) != null
                                    && (hasValue(response) || !ProviderReply.refusedForItsLimit(signal)));
                    if (limited != null && !decided) sink.error(limited);
                    else sink.next(response);
                });
    }

    private static boolean hasValue(ClientGraphQlResponse response) {
        return response.getData() instanceof Map<?, ?> fields
                && fields.values().stream().anyMatch(Objects::nonNull);
    }

    private static boolean isUnauthorized(Throwable failure) {
        return ProviderReply.refusalOf(failure) instanceof WebClientResponseException.Unauthorized;
    }
}
