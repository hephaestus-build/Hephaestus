package de.tum.cit.aet.hephaestus.agentruns.sandbox.spi;

import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Maximum duration of a review attempt. */
public record ResourceLimits(@Nullable Duration maxRuntime) {
    public static final Duration MAX_RUNTIME = Duration.ofHours(3);

    public ResourceLimits {
        Objects.requireNonNull(maxRuntime, "maxRuntime must not be null");
        if (maxRuntime.isNegative() || maxRuntime.isZero()) {
            throw new IllegalArgumentException("maxRuntime must be positive, got: " + maxRuntime);
        }
        if (maxRuntime.compareTo(MAX_RUNTIME) > 0) {
            throw new IllegalArgumentException("maxRuntime exceeds maximum (" + MAX_RUNTIME + "), got: " + maxRuntime);
        }
    }

    @Override
    public Duration maxRuntime() {
        return Objects.requireNonNull(maxRuntime);
    }
}
