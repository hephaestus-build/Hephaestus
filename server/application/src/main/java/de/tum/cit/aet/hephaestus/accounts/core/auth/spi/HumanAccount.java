package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * What {@link PeopleRegistry#ensureHuman} decided for one identity. A refusal is a normal result, not an exception: a
 * caller that handles many people skips the refused one and goes on with the others, and the transaction they share
 * stays usable (#6185).
 */
public sealed interface HumanAccount {
    /** The identity's account, created unclaimed if the identity had none. */
    record Ensured(long accountId) implements HumanAccount {}

    /**
     * The identity takes no account now. {@code existingAccountId} is the account that already owns the identity, if
     * one is stored, so that a caller can still end a grant that account holds.
     */
    record Refused(Refusal reason, @Nullable Long existingAccountId) implements HumanAccount {}

    enum Refusal {
        /** An erasure restricts the identity, or is erasing it now. */
        ERASED("This identity is being erased."),
        /** The identity's link is disabled. */
        DISABLED("This identity is disabled."),
        /** The account that owns the identity is being erased, or is gone. */
        OWNER_ERASED("This account is being erased.");

        private final String message;

        Refusal(String message) {
            this.message = message;
        }

        /** The sentence a person sees when the refusal ends their request. */
        public String message() {
            return message;
        }
    }

    /** The account if the identity takes one; empty for a refusal. */
    default Optional<Long> account() {
        return this instanceof Ensured ensured ? Optional.of(ensured.accountId()) : Optional.empty();
    }

    /** The account, for a caller that acts for this one person only and cannot go on without it. */
    default long requireAccountId() {
        return switch (this) {
            case Ensured ensured -> ensured.accountId();
            case Refused refused -> throw new HumanAccountRefusedException(refused.reason());
        };
    }
}
