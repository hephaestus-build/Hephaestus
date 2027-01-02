package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckValidity;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.UnverifiableReason;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * @param capturedAt when the capture read the work. A later check that found the work unchanged is not recorded.
 *     Null when the record of the capture is missing.
 */
public record Freshness(CheckValidity validity, @Nullable Instant capturedAt) {
    public Freshness {
        Objects.requireNonNull(validity, "validity");
        if (validity instanceof CheckValidity.Unverifiable missing
                && missing.reason() == UnverifiableReason.RECORD_MISSING
                && capturedAt != null)
            throw new IllegalArgumentException("A check without its record has no verification time");
    }

    public Currentness currentness() {
        return validity.currentness();
    }

    public @Nullable UnverifiableReason unverifiableReason() {
        return validity instanceof CheckValidity.Unverifiable missing ? missing.reason() : null;
    }

    /** Only a change to the revision or to a part the check read establishes a change here. */
    public static Freshness compared(Currentness work, @Nullable Instant capturedAt) {
        return switch (work) {
            case CURRENT -> current(capturedAt);
            case STALE -> lapsed(NoLongerHolds.WORK_CHANGED, capturedAt);
            case UNVERIFIABLE ->
                new Freshness(new CheckValidity.Unverifiable(UnverifiableReason.WORK_UNREADABLE), capturedAt);
        };
    }

    public static Freshness current(@Nullable Instant capturedAt) {
        return new Freshness(new CheckValidity.Current(), capturedAt);
    }

    public static Freshness lapsed(NoLongerHolds reason, @Nullable Instant capturedAt) {
        return new Freshness(new CheckValidity.Old(reason, false), capturedAt);
    }

    public Freshness checked(long pinnedMeaning, long currentMeaning) {
        return new Freshness(CheckValidity.decide(validity, pinnedMeaning, currentMeaning), capturedAt);
    }

    public static Freshness recordMissing() {
        return new Freshness(new CheckValidity.Unverifiable(UnverifiableReason.RECORD_MISSING), null);
    }
}
