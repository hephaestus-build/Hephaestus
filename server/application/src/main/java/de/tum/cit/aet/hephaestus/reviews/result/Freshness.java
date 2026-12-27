package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultValidity;
import de.tum.cit.aet.hephaestus.reviews.spi.UnverifiableReason;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * @param capturedAt when the capture read the work. A later check that found the work unchanged is not recorded.
 *     Null when the record of the capture is missing.
 */
public record Freshness(ResultValidity validity, @Nullable Instant capturedAt) {
    public Freshness {
        Objects.requireNonNull(validity, "validity");
        if (validity instanceof ResultValidity.Unverifiable missing
                && missing.reason() == UnverifiableReason.RECORD_MISSING
                && capturedAt != null)
            throw new IllegalArgumentException("A result without its record has no verification time");
    }

    public Currentness currentness() {
        return validity.currentness();
    }

    public @Nullable UnverifiableReason unverifiableReason() {
        return validity instanceof ResultValidity.Unverifiable missing ? missing.reason() : null;
    }

    /** Only a comparison of the fingerprints of existing work can establish a change here. */
    static Freshness compared(Currentness work, @Nullable Instant capturedAt) {
        return switch (work) {
            case CURRENT -> current(capturedAt);
            case STALE -> ended(ResultEndReason.WORK_CHANGED, capturedAt);
            case UNVERIFIABLE ->
                new Freshness(new ResultValidity.Unverifiable(UnverifiableReason.WORK_UNREADABLE), capturedAt);
        };
    }

    public static Freshness current(@Nullable Instant capturedAt) {
        return new Freshness(new ResultValidity.Current(), capturedAt);
    }

    static Freshness ended(ResultEndReason reason, @Nullable Instant capturedAt) {
        return new Freshness(new ResultValidity.Old(reason, false), capturedAt);
    }

    Freshness checked(@Nullable ResultEndReason ended, long pinnedMeaning, long currentMeaning) {
        var work = ended == null ? validity : new ResultValidity.Old(ended, false);
        return new Freshness(ResultValidity.decide(work, pinnedMeaning, currentMeaning), capturedAt);
    }

    public static Freshness recordMissing() {
        return new Freshness(new ResultValidity.Unverifiable(UnverifiableReason.RECORD_MISSING), null);
    }
}
