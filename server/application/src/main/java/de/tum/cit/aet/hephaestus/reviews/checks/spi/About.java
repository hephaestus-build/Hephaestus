package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import org.jspecify.annotations.Nullable;

/**
 * What a target, a check or a problem is about: the work, or the contribution of one person in one role.
 * Somebody who never signed in has an unclaimed account, so their work has checks too.
 *
 * @param accountId the Hephaestus account, or null for the work
 * @param role the account's role on the item, as the tool names it; null exactly when {@code accountId} is
 */
public record About(@Nullable Long accountId, @Nullable String role) {
    public static final About WORK = new About(null, null);

    public About {
        if ((accountId == null) != (role == null)) throw new IllegalArgumentException("Only an account has a role");
    }

    public static About account(long accountId, String role) {
        return new About(accountId, role);
    }

    public boolean isWork() {
        return accountId == null;
    }
}
