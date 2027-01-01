package de.tum.cit.aet.hephaestus.context.entities.items.scm.common;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import reactor.core.publisher.Mono;

/** Wait outside the transport timeout. Only a read may repeat after a provider refusal. */
public final class ScmGraphQlRead {
    private static final Duration INLINE_WAIT = Duration.ofMinutes(2);

    private static final int NAMED_ERRORS = 5;
    private static final int NAMED_FIELDS = 12;

    private ScmGraphQlRead() {}

    public static boolean rateLimited(ClientGraphQlResponse response) {
        return ProviderReply.classify(ProviderReply.graphQlSignal(response, null, error -> false), Instant.now())
                instanceof ProviderReply.Throttled;
    }

    /**
     * Why this answer is not whole, or null. Any error refuses it: an error at a field that is never null also empties
     * the object around it. The reason names the type and the path of a few errors. It leaves out their text, and the
     * type and path come from outside, so it writes only what can be a type or a field name.
     */
    public static @Nullable String refusal(ClientGraphQlResponse response) {
        var errors = response.getErrors();
        if (errors.isEmpty()) return response.isValid() ? null : "no data";
        return "GraphQL errors (" + errors.size() + "): "
                + IntStream.range(0, errors.size())
                        .mapToObj(index -> nameOf(
                                ProviderReply.errorType(response, index),
                                errors.get(index).getParsedPath()))
                        .distinct()
                        .limit(NAMED_ERRORS)
                        .collect(Collectors.joining("; "));
    }

    private static String nameOf(@Nullable String type, List<Object> path) {
        String fields = path.stream()
                // A number is only the place in a list.
                .filter(segment -> !(segment instanceof Number))
                .limit(NAMED_FIELDS)
                .map(segment -> segment instanceof String name && name.matches("[A-Za-z_]{1,32}") ? name : "?")
                .collect(Collectors.joining("."));
        return (type != null && type.matches("[A-Z_]{1,32}") ? type : "other type")
                + (fields.isEmpty() ? " without a path" : " at " + fields);
    }

    /** The client ends each attempt in its own time. The wait for a limit is not a part of that time. */
    public static @Nullable ClientGraphQlResponse execute(GraphQlClient.RequestSpec request) {
        Mono<ClientGraphQlResponse> read = Mono.defer(request::execute);
        try {
            return attempt(read);
        } catch (ProviderReply.ThrottleException throttle) {
            Duration wait = Duration.between(Instant.now(), throttle.until());
            if (wait.compareTo(INLINE_WAIT) > 0) throw throttle;
            try {
                if (wait.isPositive()) Thread.sleep(wait);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throttle.addSuppressed(interrupted);
                throw throttle;
            }
        }
        // One replay only. A second refusal leaves the new deadline in the credential's throttle.
        return attempt(read);
    }

    private static @Nullable ClientGraphQlResponse attempt(Mono<ClientGraphQlResponse> read) {
        try {
            return read.block();
        } catch (RuntimeException failure) {
            var throttle = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
            if (throttle != null) throw throttle;
            var ended = ProviderReply.causeOf(failure, ConnectionEndedException.class);
            if (ended != null) throw ended;
            throw failure;
        }
    }
}
