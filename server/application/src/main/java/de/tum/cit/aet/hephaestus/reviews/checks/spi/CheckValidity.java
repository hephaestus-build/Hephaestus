package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Whether the check still describes the work under the current practice. */
public sealed interface CheckValidity {
    record Current() implements CheckValidity {}

    /** A practice can change independently of the work and of a newer check. */
    record Old(@Nullable NoLongerHolds reason, boolean practiceChanged) implements CheckValidity {
        public Old {
            if (reason == null && !practiceChanged) throw new IllegalArgumentException("An old check needs a reason");
        }
    }

    record Unverifiable(UnverifiableReason reason) implements CheckValidity {
        public Unverifiable {
            Objects.requireNonNull(reason);
        }
    }

    /** A known change is decisive even if the work cannot be checked now. */
    static CheckValidity decide(CheckValidity work, long pinnedMeaning, long currentMeaning) {
        if (pinnedMeaning == currentMeaning) return work;
        return new Old(work instanceof Old old ? old.reason() : null, true);
    }

    default Currentness currentness() {
        return switch (this) {
            case Current _ -> Currentness.CURRENT;
            case Old _ -> Currentness.STALE;
            case Unverifiable _ -> Currentness.UNVERIFIABLE;
        };
    }
}
