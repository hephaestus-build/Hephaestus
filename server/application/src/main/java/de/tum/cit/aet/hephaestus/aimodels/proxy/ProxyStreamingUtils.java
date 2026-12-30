package de.tum.cit.aet.hephaestus.aimodels.proxy;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.UnaryOperator;
import javax.net.ssl.SSLHandshakeException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Shared utilities for HTTP proxy controllers that need SSE streaming support.
 *
 * <p>Used today by the LLM proxy; written to be reusable by any future proxy endpoint. All methods are stateless
 * and thread-safe.
 */
public final class ProxyStreamingUtils {

    private static final Logger log = LoggerFactory.getLogger(ProxyStreamingUtils.class);

    /** HTTP hop-by-hop headers that must not be forwarded through a proxy (lowercase for case-insensitive matching). */
    private static final Set<String> HOP_BY_HOP_HEADERS_LOWER = Set.of(
            HttpHeaders.CONNECTION.toLowerCase(Locale.ROOT),
            "keep-alive",
            HttpHeaders.PROXY_AUTHENTICATE.toLowerCase(Locale.ROOT),
            HttpHeaders.PROXY_AUTHORIZATION.toLowerCase(Locale.ROOT),
            HttpHeaders.TE.toLowerCase(Locale.ROOT),
            HttpHeaders.TRAILER.toLowerCase(Locale.ROOT),
            HttpHeaders.TRANSFER_ENCODING.toLowerCase(Locale.ROOT),
            HttpHeaders.UPGRADE.toLowerCase(Locale.ROOT));

    private ProxyStreamingUtils() {}

    /**
     * Filter hop-by-hop headers from a set of HTTP headers.
     * Comparison is case-insensitive per RFC 7230 Section 6.1.
     *
     * @param headers the original headers
     * @return a new {@link HttpHeaders} instance with hop-by-hop headers removed
     */
    public static HttpHeaders filterHopByHopHeaders(HttpHeaders headers) {
        // Build dynamic set: fixed RFC list + any headers named in Connection header value
        Set<String> toStrip = new HashSet<>(HOP_BY_HOP_HEADERS_LOWER);
        List<String> connectionValues = headers.get(HttpHeaders.CONNECTION);
        if (connectionValues != null) {
            for (String val : connectionValues) {
                for (String token : val.split(",", -1)) {
                    String trimmed = token.trim();
                    if (!trimmed.isEmpty()) {
                        toStrip.add(trimmed.toLowerCase(Locale.ROOT));
                    }
                }
            }
        }

        HttpHeaders filtered = new HttpHeaders();
        headers.forEach((name, values) -> {
            if (!toStrip.contains(name.toLowerCase(Locale.ROOT))) {
                filtered.put(name, values);
            }
        });
        return filtered;
    }

    /** One part of an upstream response, in order: its head, then its body. */
    public sealed interface Part permits Head, Body {}

    /**
     * The upstream status and headers, hop-by-hop headers removed.
     *
     * @param stream whether the body is an SSE stream, which is forwarded as it arrives; any other body is buffered
     */
    public record Head(int status, HttpHeaders headers, boolean stream) implements Part {}

    /** One SSE chunk as it arrived, or the whole body of any other response. */
    @SuppressWarnings("ArrayRecordComponent") // upstream bytes; never compared, hashed or printed
    public record Body(byte[] bytes) implements Part {}

    /**
     * The parts of one upstream response, for {@code exchangeToFlux}: the response lives exactly as long as they are
     * read. Each SSE chunk is copied out and its buffer released at once, so a part that waits in a queue, or is
     * dropped when the exchange is cancelled, holds no pooled memory.
     *
     * @param bodyLimit how long an SSE body may run once it starts; {@code null} when the caller's own limit on the
     *     whole exchange is the only one
     */
    public static Flux<Part> parts(ClientResponse clientResp, @Nullable Duration bodyLimit) {
        return parts(clientResp, bodyLimit, UnaryOperator.identity());
    }

    /**
     * As {@link #parts(ClientResponse, Duration)}, but reads each response body through {@code body}: a caller bounds or
     * cancels the stream there, and the response ends with what it relayed.
     */
    public static Flux<Part> parts(
            ClientResponse clientResp, @Nullable Duration bodyLimit, UnaryOperator<Flux<DataBuffer>> body) {
        MediaType contentType = clientResp.headers().contentType().orElse(null);
        var head = new Head(
                clientResp.statusCode().value(),
                filterHopByHopHeaders(clientResp.headers().asHttpHeaders()),
                contentType != null && contentType.isCompatibleWith(MediaType.TEXT_EVENT_STREAM));
        if (!head.stream()) {
            return Flux.<Part>concat(
                    Mono.just(head),
                    clientResp
                            .mutate()
                            .body(body)
                            .build()
                            .bodyToMono(byte[].class)
                            .defaultIfEmpty(new byte[0])
                            .map(Body::new));
        }
        Flux<Part> chunks = body.apply(clientResp.bodyToFlux(DataBuffer.class))
                .doOnDiscard(DataBuffer.class, DataBufferUtils::release)
                .map(ProxyStreamingUtils::copyAndRelease);
        return Flux.<Part>concat(Mono.just(head), bodyLimit == null ? chunks : endingAfter(chunks, bodyLimit));
    }

    /** Whether no connection to the upstream was made, so no byte of the request left. */
    public static boolean neverConnected(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException
                    || cause instanceof NoRouteToHostException
                    || cause instanceof UnknownHostException
                    || cause instanceof SSLHandshakeException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Ends {@code source} with a {@link TimeoutException} once {@code limit} has passed, counted from subscription. When it
     * fires, the timeout operator cancels the source itself, whether or not anything downstream is reading. Every
     * item's timer counts down to the same instant, so no item extends the limit.
     */
    private static <T> Flux<T> endingAfter(Flux<T> source, Duration limit) {
        return Flux.defer(() -> {
            var clock = Schedulers.parallel();
            long startedAt = clock.now(TimeUnit.NANOSECONDS);
            Mono<Long> rest = Mono.defer(() -> Mono.delay(
                    Duration.ofNanos(Math.max(0L, limit.toNanos() - (clock.now(TimeUnit.NANOSECONDS) - startedAt))),
                    clock));
            return source.timeout(rest, item -> rest);
        });
    }

    private static Part copyAndRelease(DataBuffer buffer) {
        try {
            byte[] bytes = new byte[buffer.readableByteCount()];
            buffer.read(bytes);
            return new Body(bytes);
        } finally {
            DataBufferUtils.release(buffer);
        }
    }
}
