package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What still holds of a result. The practice can change independently of the work or the end of the result.
 * A known change is decisive even if the work cannot be checked now.
 *
 * @param reason what ended the result, or the change in the work that would end it on the next check
 * @param practiceChanged whether the current practice asks a different question
 */
public record ResultValidity(
        Currentness currentness, @Nullable ResultEndReason reason, boolean practiceChanged) {
    public ResultValidity {
        Objects.requireNonNull(currentness);
        if ((currentness == Currentness.STALE) != (reason != null || practiceChanged))
            throw new IllegalArgumentException("Only a stale result has reasons for a change");
    }

    /** The source comparison checks only the work. An ended result has its own recorded reason. */
    public static ResultValidity decide(Currentness work, @Nullable ResultEndReason ended, boolean practiceChanged) {
        var reason = ended != null ? ended : work == Currentness.STALE ? ResultEndReason.WORK_CHANGED : null;
        return new ResultValidity(
                reason != null || practiceChanged ? Currentness.STALE : work, reason, practiceChanged);
    }
}
