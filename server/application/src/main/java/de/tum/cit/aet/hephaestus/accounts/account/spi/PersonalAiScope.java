package de.tum.cit.aet.hephaestus.accounts.account.spi;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;

/**
 * The person's confirmation that their AI choice also covers personal AI conversations. A new AI choice clears it
 * ({@link AccountDirectory#setAiChoice}).
 */
public interface PersonalAiScope {
    /**
     * Records that the AI choice that the person saw, {@code shown}, also covers personal conversations, while it is
     * still the account's choice. The caller must take
     * {@link de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals#holdForAccount} with {@code RECORD_UPDATE}
     * in the same transaction. The fence admits an active account without a processing restriction and locks its
     * row. A new choice either commits first and prevents this confirmation, or waits for it and then clears it.
     * A confirmed scope stays as it is, and a choice of no AI records nothing.
     *
     * @return {@code false} when the account's choice is no longer {@code shown}; nothing was written
     */
    boolean confirmAiPersonalScope(long accountId, AiChoice shown);

    /** Clears the personal scope, so personal conversations stop until the person confirms it again. */
    void withdrawAiPersonalScope(long accountId);
}
