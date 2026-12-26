package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Whether the result still describes the work under the current practice. */
public sealed interface ResultValidity {
    record Current() implements ResultValidity {}

    /** A practice can change independently of the work or the end of a result. */
    record Old(@Nullable ResultEndReason reason, boolean practiceChanged) implements ResultValidity {
        public Old {
            if (reason == null && !practiceChanged) throw new IllegalArgumentException("An old result needs a reason");
        }
    }

    record Unverifiable(UnverifiableReason reason) implements ResultValidity {
        public Unverifiable {
            Objects.requireNonNull(reason);
        }
    }

    /** A known change is decisive even if the work cannot be checked now. */
    static ResultValidity decide(
            ResultValidity work, @Nullable ResultEndReason ended, String pinnedDigest, String currentDigest) {
        boolean practiceChanged = !pinnedDigest.equals(currentDigest);
        if (ended != null) return new Old(ended, practiceChanged);
        if (!practiceChanged) return work;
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
