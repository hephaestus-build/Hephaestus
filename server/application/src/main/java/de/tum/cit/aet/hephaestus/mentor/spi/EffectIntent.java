package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * An admitted effect, immutable once written. Its delivery key is stable across retries, leases and restores.
 * A restore reads a post by its delivery key. For a retract, it reads the original post by the original's key.
 * A notice has no request. A retract has the request of the effect it removes, if any. Every other effect belongs
 * to a request, whose ID the app continuation links to. An answer always has its basis.
 */
public record EffectIntent(
        EffectRef ref,
        String key,
        EffectKind kind,
        @Nullable RequestRef request,
        Audience audience,
        Route route,
        ScopeStamp scope,
        @Nullable BasisRef basis,
        Instant deadline) {
    public EffectIntent {
        if (request == null
                && kind != EffectKind.RETENTION_NOTICE
                && kind != EffectKind.UNPROMPTED_NOTICE
                && kind != EffectKind.RETRACT) {
            throw new IllegalArgumentException(kind + " belongs to a request");
        }
        if (basis == null && kind == EffectKind.ANSWER) throw new IllegalArgumentException("An answer has a basis");
    }
}
