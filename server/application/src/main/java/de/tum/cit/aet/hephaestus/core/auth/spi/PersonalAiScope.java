package de.tum.cit.aet.hephaestus.core.auth.spi;

/**
 * The person's confirmation that their AI choice also covers personal AI conversations. A new AI choice clears it
 * ({@link AccountDirectory#setAiChoice}).
 */
public interface PersonalAiScope {
    /**
     * Records that the account's current AI choice also covers personal conversations. A confirmed scope stays as it
     * is. A choice that allows no AI, or no choice, records nothing: there is nothing for the scope to cover.
     */
    void confirmAiPersonalScope(long accountId);

    /** Clears the personal scope, so personal conversations stop until the person confirms it again. */
    void withdrawAiPersonalScope(long accountId);
}
