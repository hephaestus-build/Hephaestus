package de.tum.cit.aet.hephaestus.mentor.spi;

import org.jspecify.annotations.Nullable;

/**
 * Where the removal of one post stands. {@code DELIVERED} and {@code ABSENT} count as removed; {@code REFUSED} and
 * {@code UNCONFIRMED} go to the administrator's list. The retract's own deadline decides when an unconfirmed removal
 * stops being pending.
 *
 * @param reason the refusal's code, set only for {@code REFUSED}
 */
public record RetractOutcome(Code code, @Nullable String reason) {
    public RetractOutcome {
        if ((reason != null) != (code == Code.REFUSED)) {
            throw new IllegalArgumentException("Only a refused removal has a reason");
        }
    }

    public enum Code {
        PENDING,
        DELIVERED,
        ABSENT,
        REFUSED,
        UNCONFIRMED
    }

    public boolean terminal() {
        return code != Code.PENDING;
    }
}
