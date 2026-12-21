package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import org.jspecify.annotations.Nullable;

/**
 * The person's confirmation that their AI choice also covers personal AI conversations. A new AI choice clears it
 * ({@link AccountDirectory#setAiChoice}).
 */
public interface PersonalAiScope {
    /**
     * The version of the confirmation text, which the client sends with the confirmation. Raise it here and in {@code
     * PersonalUseControl.tsx} when the text names something new that a question reads: everybody then confirms again.
     */
    int TEXT_VERSION = 2;

    /**
     * Records that the AI choice that the person saw, {@code shown}, also covers personal conversations, while it is
     * still the account's choice. The caller must take
     * {@link de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence#holdForAccountRecordUpdate}
     * in the same transaction. The fence admits an active account without a processing restriction and locks its
     * row. A new choice either commits first and prevents this confirmation, or waits for it and then clears it.
     * A confirmed scope stays as it is, and a choice of no AI records nothing.
     *
     * @param shownVersion the version of the text that the person read, or {@code null} from a page that sends none
     * @return {@code false} when the account's choice is no longer {@code shown}, or the text is no longer the present
     *     one; nothing was written
     */
    boolean confirmAiPersonalScope(long accountId, AiChoice shown, @Nullable Integer shownVersion);

    /** Clears the personal scope, so personal conversations stop until the person confirms it again. */
    void withdrawAiPersonalScope(long accountId);
}
