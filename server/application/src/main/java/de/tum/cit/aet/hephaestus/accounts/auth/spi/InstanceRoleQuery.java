package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import java.util.Optional;

/** The instance role of an account from the database row, for a check that runs without the account's session token. */
public interface InstanceRoleQuery {
    /** Whether an active account is an instance admin. Empty for an account that is not active, because it cannot act. */
    Optional<Boolean> activeInstanceAdmin(long accountId);
}
