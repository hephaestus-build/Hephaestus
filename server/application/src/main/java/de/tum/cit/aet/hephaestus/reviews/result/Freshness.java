package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultValidity;
import de.tum.cit.aet.hephaestus.reviews.spi.UnverifiableReason;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Whether a result still describes the work, and what is known about it.
 *
 * @param unverifiableReason why the currentness is {@link Currentness#UNVERIFIABLE}; null for any other currentness
 * @param capturedAt when the result's capture read the work: the result describes the work as of that time. A later
 *     check that found the work unchanged is not recorded. Null when the record of that capture is missing.
 */
public record Freshness(
        ResultValidity validity,
        @Nullable UnverifiableReason unverifiableReason,
        @Nullable Instant capturedAt) {
    public Freshness {
        Objects.requireNonNull(validity, "validity");
        if ((validity.currentness() == Currentness.UNVERIFIABLE) != (unverifiableReason != null))
            throw new IllegalArgumentException("Only an unverifiable result has an unverifiable reason");
        if (unverifiableReason == UnverifiableReason.RECORD_MISSING && capturedAt != null)
            throw new IllegalArgumentException("A result without its record has no verification time");
    }

    public Currentness currentness() {
        return validity.currentness();
    }

    static Freshness compared(Currentness work, @Nullable Instant capturedAt) {
        return new Freshness(
                ResultValidity.decide(work, null, false),
                work == Currentness.UNVERIFIABLE ? UnverifiableReason.WORK_UNREADABLE : null,
                capturedAt);
    }

    public static Freshness current(@Nullable Instant capturedAt) {
        return compared(Currentness.CURRENT, capturedAt);
    }

    static Freshness ended(ResultEndReason reason, @Nullable Instant capturedAt) {
        return new Freshness(ResultValidity.decide(Currentness.STALE, reason, false), null, capturedAt);
    }

    Freshness withPractice(boolean changed) {
        if (!changed || validity.practiceChanged()) return this;
        return new Freshness(ResultValidity.decide(currentness(), validity.reason(), true), null, capturedAt);
    }

    public static Freshness recordMissing() {
        return new Freshness(
                ResultValidity.decide(Currentness.UNVERIFIABLE, null, false), UnverifiableReason.RECORD_MISSING, null);
    }
}
