package de.tum.cit.aet.hephaestus.accounts.auth.domain;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** What a person permits, from the least to the most. */
@NamedInterface("auth-types")
public enum AiChoice {
    NO_AI,
    IN_HOUSE_ONLY,
    CLOUD;

    /**
     * Whether this choice permits less than the answer before it. Without an answer, only the reviews of a team
     * workspace run, and only {@link #NO_AI} stops those.
     */
    public boolean permitsLessThan(@Nullable AiChoice before) {
        return before == null ? this == NO_AI : compareTo(before) < 0;
    }
}
