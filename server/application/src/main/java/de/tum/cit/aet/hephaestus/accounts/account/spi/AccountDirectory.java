package de.tum.cit.aet.hephaestus.accounts.account.spi;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import org.jspecify.annotations.Nullable;

public interface AccountDirectory {
    /** Locks an account eligible for retention in the caller's transaction. */
    boolean holdForRetention(long accountId);

    void setFeedbackDeliveryEnabled(long accountId, boolean enabled);

    /** @param wording the version of the wording that the person saw when they made the choice */
    void setAiChoice(long accountId, @Nullable AiChoice choice, @Nullable String wording);

    /** Sets the account's IANA time zone id; {@code null} clears it. */
    void setTimeZone(long accountId, @Nullable String timeZone);
}
