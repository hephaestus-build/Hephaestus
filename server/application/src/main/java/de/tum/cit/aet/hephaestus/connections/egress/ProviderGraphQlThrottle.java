package de.tum.cit.aet.hephaestus.connections.egress;

import de.tum.cit.aet.hephaestus.connections.api.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.api.ProviderReply.ThrottleException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.http.HttpHeaders;
import org.springframework.modulith.NamedInterface;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;

/** Holds ordinary GraphQL reads behind the provider's deadline, keyed by endpoint and credential. */
@NamedInterface(name = "api", propagate = false)
public final class ProviderGraphQlThrottle implements GraphQlClientInterceptor {

    private static final String ATTRIBUTE = ProviderGraphQlThrottle.class.getName();

    /** An installation's quota survives the refresh of its short-lived access token. */
    public static final String INSTALLATION_ATTRIBUTE = ATTRIBUTE + ".installation";

    private record Credential(String endpoint, String digest) {}

    private static final class Read {
        final ProviderReply.Exchange exchange = new ProviderReply.Exchange();
        volatile @Nullable Credential credential;
    }

    private final Clock clock;
    private final ConcurrentMap<Credential, Instant> deadlines = new ConcurrentHashMap<>();

    public ProviderGraphQlThrottle(Clock clock) {
        this.clock = clock;
    }

    public ExchangeFilterFunction capture(String callerExchangeAttribute) {
        return (request, next) -> Mono.defer(() -> {
            if (request.attribute(callerExchangeAttribute).isPresent()
                    || !(request.attributes().get(ATTRIBUTE) instanceof Read read)) {
                return next.exchange(request);
            }
            String identity = request.attribute(INSTALLATION_ATTRIBUTE)
                    .map(id -> "installation:" + id)
                    .orElseGet(() -> digest(request.headers().getFirst(HttpHeaders.AUTHORIZATION)));
            Credential credential = new Credential(request.url().toString(), identity);
            read.credential = credential;
            Instant now = clock.instant();
            Instant until =
                    deadlines.computeIfPresent(credential, (key, deadline) -> deadline.isAfter(now) ? deadline : null);
            if (until != null) return Mono.error(new ThrottleException(until));
            return next.exchange(request)
                    .doOnNext(response -> read.exchange.record(
                            response.statusCode().value(),
                            ProviderReply.headersOf(response.headers().asHttpHeaders())));
        });
    }

    @Override
    public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
        Read read = new Read();
        request.getAttributes().put(ATTRIBUTE, read);
        return chain.next(request)
                .onErrorMap(failure -> {
                    var refusal = ProviderReply.refusalOf(failure);
                    var credential = read.credential;
                    if (refusal == null || credential == null) return failure;
                    var throttle = pause(credential, ProviderReply.signalOf(refusal));
                    return throttle != null ? throttle : failure;
                })
                .<ClientGraphQlResponse>handle((response, sink) -> {
                    var credential = read.credential;
                    if (credential != null) {
                        var failure =
                                pause(credential, ProviderReply.graphQlSignal(response, read.exchange, error -> false));
                        if (failure != null) {
                            sink.error(failure);
                            return;
                        }
                    }
                    sink.next(response);
                });
    }

    private @Nullable ThrottleException pause(Credential credential, ProviderReply.Signal signal) {
        Instant now = clock.instant();
        if (!(ProviderReply.classify(signal, now) instanceof ProviderReply.Throttled throttle)) return null;
        deadlines.values().removeIf(deadline -> !deadline.isAfter(now));
        Instant until = deadlines.merge(
                credential, throttle.until(), (previous, next) -> previous.isAfter(next) ? previous : next);
        return new ThrottleException(until);
    }

    private static String digest(@Nullable String authorization) {
        if (authorization == null) return "";
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(authorization.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
