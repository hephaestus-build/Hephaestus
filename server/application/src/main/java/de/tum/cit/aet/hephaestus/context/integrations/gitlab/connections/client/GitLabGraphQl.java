package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client;

import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.GraphQlMutations;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabGraphQlModel;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import io.micrometer.core.instrument.Counter;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** The GraphQL half of {@link GitLabClient}. Each attempt takes the credential of its time and asks the limits. */
final class GitLabGraphQl {
    private static final String PATH = "/api/graphql";
    private static final String ATTEMPT = GitLabGraphQl.class.getName() + ".attempt";
    private static final Pattern OPERATION = Pattern.compile("\\b(?:query|mutation)\\s+(\\w+)");

    /** What GitLab says about the stored token of a connection. */
    interface TokenObserver {
        /** @param askedAt when the call began */
        void observed(GitLabCredential credential, Instant askedAt, boolean refused);
    }

    /** @param seen what the transport saw of the answer, once there is one */
    private record Attempt(
            GitLabCredential credential,
            TokenObserver observer,
            AtomicReference<ProviderReply.@Nullable Exchange> seen) {}

    private final HttpGraphQlClient base;
    private final GitLabLimits limits;
    private final ProviderReads reads;
    private final GraphQlMutations mutations;
    private final Counter limitsInBody;
    private final TokenObserver observer;

    GitLabGraphQl(
            WebClient http,
            GitLabGraphQlModel model,
            GitLabLimits limits,
            ProviderReads reads,
            GraphQlMutations mutations,
            Counter limitsInBody,
            TokenObserver observer) {
        this.base = HttpGraphQlClient.builder(
                        // Supply the absolute URI before the shared request filters inspect the destination.
                        http.mutate()
                                .filters(filters -> filters.addFirst(GitLabGraphQl::authorize))
                                .build())
                .url(PATH)
                .documentSource(model.documents())
                .build();
        this.limits = limits;
        this.reads = reads;
        this.mutations = mutations;
        this.limitsInBody = limitsInBody;
        this.observer = observer;
    }

    /** @param answeredAt gets the time of each answer to a read by the clock of GitLab, or null if nobody asks for it */
    HttpGraphQlClient client(
            Supplier<GitLabCredential> credentials,
            Duration longest,
            @Nullable ProviderWriteGuard guard,
            @Nullable Consumer<Instant> answeredAt) {
        var bound = OrganizationJobs.captureSupplier(credentials);
        var organization = OrganizationContext.current();
        TokenObserver scoped = organization
                .<TokenObserver>map(owner ->
                        (credential, at, refused) -> owner.bind().run(() -> observer.observed(credential, at, refused)))
                .orElse(observer);
        GraphQlClientInterceptor calls = new GraphQlClientInterceptor() {
            @Override
            public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
                if (mutations.nameOf(request) == null) {
                    var read = reads.readAsync(
                            "GitLab GraphQL", longest, left -> attempt(request, chain, bound.get(), scoped, null));
                    return answeredAt == null ? read : read.doOnNext(answer -> tellTime(request, answeredAt));
                }
                if (guard == null) return Mono.error(new IllegalStateException("The client may only read"));
                return Mono.defer(() -> attempt(request, chain, bound.get(), scoped, guard))
                        .timeout(longest);
            }
        };
        return base.mutate().interceptor(calls).build();
    }

    /** @param guard set for a write, asked as the last step before the request leaves */
    private Mono<ClientGraphQlResponse> attempt(
            ClientGraphQlRequest request,
            GraphQlClientInterceptor.Chain chain,
            GitLabCredential credential,
            TokenObserver scoped,
            @Nullable ProviderWriteGuard guard) {
        var named = OPERATION.matcher(request.getDocument());
        String operation = named.find() ? named.group(1) : "anonymous";
        var names = GitLabLimits.names(credential.serverUrl(), credential.token(), "GraphQL", operation);
        limits.check(names);
        var attempt = new Attempt(credential, scoped, new AtomicReference<>());
        request.getAttributes().put(ATTEMPT, attempt);
        Instant askedAt = limits.now();
        if (guard != null) guard.requireAllowed("scm.graphql." + operation);
        return chain.next(request)
                .onErrorResume(failure -> refused(names, askedAt, attempt, failure))
                .flatMap(answer -> answered(names, askedAt, attempt, answer, guard != null));
    }

    private Mono<ClientGraphQlResponse> refused(
            GitLabLimits.Names names, Instant askedAt, Attempt attempt, Throwable failure) {
        var refusal = ProviderReply.refusalOf(failure);
        if (refusal == null) return Mono.error(failure);
        var limited = limits.limited(names, askedAt, refusal);
        if (limited != null) return Mono.error(limited);
        return refusal instanceof WebClientResponseException.Unauthorized
                ? observe(attempt, askedAt, true).then(Mono.error(failure))
                : Mono.error(failure);
    }

    private Mono<ClientGraphQlResponse> answered(
            GitLabLimits.Names names, Instant askedAt, Attempt attempt, ClientGraphQlResponse answer, boolean write) {
        var signal = ProviderReply.graphQlSignal(answer, attempt.seen().get(), error -> false);
        var limited = limits.limitedInBody(names, askedAt, signal);
        if (limited != null) {
            // The client already counts a limit that is the status of the answer.
            if (signal.status() == 200) limitsInBody.increment();
            // A page with a gap would be stored as if it were whole, so a read ends. A write that has a value happened,
            // and after an error that is no refusal it may have.
            boolean decided = write && (hasValue(answer) || !ProviderReply.refusedForItsLimit(signal));
            return decided ? Mono.just(answer) : Mono.error(limited);
        }
        // UNAUTHORIZED can be a refusal that a good token gets. Only UNAUTHENTICATED is about the token.
        boolean refused = answer.getErrors().stream()
                .anyMatch(error -> "UNAUTHENTICATED"
                                .equals(error.getExtensions().get("type"))
                        || "UNAUTHENTICATED".equals(error.getExtensions().get("code")));
        if (!refused && (!answer.isValid() || !answer.getErrors().isEmpty())) return Mono.just(answer);
        return observe(attempt, askedAt, refused).thenReturn(answer);
    }

    /** The attribute holds the last attempt, and that one brought the answer. */
    private static void tellTime(ClientGraphQlRequest request, Consumer<Instant> answeredAt) {
        var attempt = (Attempt) Objects.requireNonNull(request.getAttributes().get(ATTEMPT));
        var seen = attempt.seen().get();
        String date = seen == null ? null : seen.headers().get("date");
        if (date == null) return;
        Instant time;
        try {
            time = DateTimeFormatter.RFC_1123_DATE_TIME.parse(date, Instant::from);
        } catch (DateTimeParseException unreadable) {
            return;
        }
        answeredAt.accept(time);
    }

    private static boolean hasValue(ClientGraphQlResponse answer) {
        return answer.getData() instanceof Map<?, ?> fields
                && fields.values().stream().anyMatch(Objects::nonNull);
    }

    /** Writes to the database, so it leaves the thread of the connection. */
    private static Mono<Void> observe(Attempt attempt, Instant askedAt, boolean refused) {
        return Mono.<Void>fromRunnable(() -> attempt.observer().observed(attempt.credential(), askedAt, refused))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private static Mono<ClientResponse> authorize(ClientRequest request, ExchangeFunction next) {
        var attempt = (Attempt) request.attribute(ATTEMPT).orElseThrow();
        var credential = attempt.credential();
        var authorized = ClientRequest.from(request)
                .url(URI.create(credential.serverUrl() + PATH))
                .headers(headers -> {
                    if (credential.token() != null) headers.setBearerAuth(credential.token());
                })
                .build();
        return next.exchange(authorized)
                .doOnNext(answer -> attempt.seen()
                        .set(new ProviderReply.Exchange(
                                answer.statusCode().value(),
                                ProviderReply.headersOf(answer.headers().asHttpHeaders()))));
    }
}
