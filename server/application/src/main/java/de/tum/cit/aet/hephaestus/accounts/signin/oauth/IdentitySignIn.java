package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Checks on a provider identity and its owner, in the order that the sign-in acquires the facts. */
final class IdentitySignIn {
    /** The provider's clock and ours can differ, and a member sync can file a person seconds after their account. */
    private static final Duration CLOCK_DIFFERENCE = Duration.ofMinutes(5);

    private IdentitySignIn() {}

    static boolean allowsIntent(boolean linkOnly, boolean linking) {
        return !linkOnly || linking;
    }

    /** A later creation date can mean that the provider gave the same user ID to a different person. */
    static boolean matchesCreationDate(Instant linkedAt, Instant createdAt) {
        return !createdAt.isAfter(linkedAt.plus(CLOCK_DIFFERENCE));
    }

    /** Without a date only the person already using the account can keep using the identity. */
    static boolean withoutCreationDate(@Nullable Long ownerId, Account.Status status, @Nullable Long target) {
        return status != Account.Status.UNCLAIMED && (target == null || target.equals(ownerId));
    }

    /** A directly linked provider has no roster account to claim. */
    static boolean mayUseLink(long ownerId, @Nullable Long target, boolean claimable) {
        return target == null || ownerId == target || claimable;
    }

    enum Access {
        ALLOW,
        BLOCKED,
        SUPPRESSED
    }

    /** The locked row can be missing or have changed since the identity was read. */
    static Access lockedAccount(String status) {
        if (Account.Status.BLOCKED.name().equals(status)) return Access.BLOCKED;
        return Account.Status.ACTIVE.name().equals(status) ? Access.ALLOW : Access.SUPPRESSED;
    }
}
