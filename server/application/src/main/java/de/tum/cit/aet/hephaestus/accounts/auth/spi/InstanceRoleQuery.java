package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import java.util.Optional;

/** The instance role of an account from the database row, for a check that runs without the account's session token. */
public interface InstanceRoleQuery {
    /** Empty for an account that is not active, because it cannot act. */
    Optional<Account.AppRole> activeInstanceRole(long accountId);
}
