package de.tum.cit.aet.hephaestus.integration.scm.common;

import de.tum.cit.aet.hephaestus.work.integration.core.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import reactor.core.publisher.Mono;

/** Wait outside the transport timeout. Only a read may repeat after a provider refusal. */
public final class ScmGraphQlRead {
    private static final Duration INLINE_WAIT = Duration.ofMinutes(2);

    private ScmGraphQlRead() {}

    public static boolean rateLimited(ClientGraphQlResponse response) {
        return ProviderReply.classify(ProviderReply.graphQlSignal(response, null, error -> false), Instant.now())
                instanceof ProviderReply.Throttled;
    }

    public static @Nullable ClientGraphQlResponse execute(GraphQlClient.RequestSpec request, Duration timeout) {
        return execute(Mono.defer(request::execute), timeout);
    }

    public static @Nullable ClientGraphQlResponse execute(Mono<ClientGraphQlResponse> read, Duration timeout) {
        try {
            return attempt(read, timeout);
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
        return attempt(read, timeout);
    }

    private static @Nullable ClientGraphQlResponse attempt(Mono<ClientGraphQlResponse> read, Duration timeout) {
        try {
            return read.block(timeout);
        } catch (RuntimeException failure) {
            var throttle = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
            if (throttle != null) throw throttle;
            throw failure;
        }
    }
}
