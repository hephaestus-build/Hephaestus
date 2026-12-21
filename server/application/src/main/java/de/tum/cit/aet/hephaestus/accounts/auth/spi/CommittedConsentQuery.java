package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The account's status and choices from the database row. The projection sees committed values and writes in the
 * caller's transaction. Use it under a lock that holds the row, so concurrent writes wait until the transaction ends.
 */
public interface CommittedConsentQuery {
    Optional<Consent> committedConsent(long accountId);

    /**
     * {@code aiPersonalScopeAt} is when the person confirmed that the choice also covers personal
     * conversations, in the text that names what they read now ({@link PersonalAiScope#TEXT_VERSION}).
     */
    record Consent(
            Account.Status status,
            @Nullable AiChoice aiChoice,
            @Nullable Instant aiPersonalScopeAt) {}
}
