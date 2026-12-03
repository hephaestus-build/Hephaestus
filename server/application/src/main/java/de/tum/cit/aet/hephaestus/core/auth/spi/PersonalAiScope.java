package de.tum.cit.aet.hephaestus.core.auth.spi;

import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;

/**
 * The person's confirmation that their AI choice also covers personal AI conversations. A new AI choice clears it
 * ({@link AccountDirectory#setAiChoice}).
 */
public interface PersonalAiScope {
    /**
     * Records that the AI choice that the person saw, {@code shown}, also covers personal conversations, while it is
     * still the account's choice. It locks the account row, so a choice saved in another tab either commits first and
     * refuses this confirmation, or waits for it and then clears it. A confirmed scope stays as it is, and a choice of
     * no AI records nothing. It runs in the caller's transaction, which already holds the account's person-data write
     * fence: the fence admits only an active account with no processing restriction.
     *
     * @return {@code false} when the account's choice is no longer {@code shown}; nothing was written
     */
    boolean confirmAiPersonalScope(long accountId, AiChoice shown);

    /** Clears the personal scope, so personal conversations stop until the person confirms it again. */
    void withdrawAiPersonalScope(long accountId);
}
