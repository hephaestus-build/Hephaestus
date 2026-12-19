package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.time.Instant;
import java.util.Optional;

/**
 * Whether the person answered the first agreement card. The answer lives on the account row, so it goes with the
 * account.
 */
public interface FirstAgreementAnswers {
    /** When the person last saved or declined the card, if ever. */
    Optional<Instant> firstAgreementAnsweredAt(long accountId);

    /** Records that the person saved or declined the card now, and returns that moment. Only an active account can. */
    Instant answerFirstAgreement(long accountId);
}
