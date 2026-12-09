package de.tum.cit.aet.hephaestus.core.auth.spi;

import java.util.Collection;
import java.util.Set;

public interface AccountStatusLocks {
    /** Share-locks the account rows in the caller's transaction and returns the active ids. */
    Set<Long> holdActiveAccounts(Collection<Long> accountIds);
}
