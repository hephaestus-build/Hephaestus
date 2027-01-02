package de.tum.cit.aet.hephaestus.accounts.account.domain;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** What a person permits, from the least to the most. */
@NamedInterface("auth-types")
public enum AiChoice {
    NO_AI,
    IN_HOUSE_ONLY,
    CLOUD;

    /**
     * The form of a wording version: the date of the words that a person chose under. The webapp holds the words and
     * their version ({@code AI_CHOICE_WORDING_VERSION}), and a release keeps both in git.
     */
    public static final String WORDING_VERSION = "\\d{4}-\\d{2}-\\d{2}";

    /**
     * Whether this choice permits less than the answer before it. A missing answer does not limit team
     * reviews ({@code AiModelScope}), so every first answer except {@link #CLOUD} permits less.
     */
    public boolean permitsLessThan(@Nullable AiChoice before) {
        return before == null ? this != CLOUD : compareTo(before) < 0;
    }
}
