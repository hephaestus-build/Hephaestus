package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * An admitted effect, immutable once written. Its key is stable across retries, leases and restores, and its marker is
 * derived from the key, so a restore never mints a new one. Every effect but a notice belongs to a request, whose id
 * the app continuation links to, and a retract belongs to the request of the effect it removes: none when it removes a
 * notice. An answer always has its basis.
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
        Instant deadline,
        String marker) {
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
