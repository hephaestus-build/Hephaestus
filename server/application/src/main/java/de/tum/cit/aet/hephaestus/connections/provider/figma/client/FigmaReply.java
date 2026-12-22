package de.tum.cit.aet.hephaestus.connections.provider.figma.client;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import org.jspecify.annotations.Nullable;

public sealed interface FigmaReply<T> {
    record Ok<T>(T value) implements FigmaReply<T> {}

    record Throttle<T>(
            ProviderReply.Throttled limit,
            @Nullable String rateLimitType,
            @Nullable String planTier) implements FigmaReply<T> {}

    /** Only a rejected token permits a refresh. A forbidden file does not. */
    record Unauthorized<T>() implements FigmaReply<T> {}

    record AccessLost<T>() implements FigmaReply<T> {}

    record FileGone<T>() implements FigmaReply<T> {}

    record NodeMissing<T>(String id) implements FigmaReply<T> {}

    record Retryable<T>() implements FigmaReply<T> {}

    record Unexpected<T>(int status) implements FigmaReply<T> {}
}
