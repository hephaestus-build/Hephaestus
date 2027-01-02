package de.tum.cit.aet.hephaestus.accounts.account.spi;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import java.util.Collection;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** What the accounts of people allow now: whether they are active, and the AI that each person chose. */
public interface AccountStandings {
    /** The standing of these accounts as committed now. An account that does not exist has no entry. */
    Map<Long, Standing> standings(Collection<Long> accountIds);

    /**
     * As {@link #standings}, share-locked in id order until the caller's transaction ends: a block, a removal and a new
     * AI choice then commit after the caller. It does not wait, so an account that another transaction changes now has
     * no entry. Requires a transaction.
     */
    Map<Long, Standing> tryHoldStandings(Collection<Long> accountIds);

    /** @param aiChoice null when the person has made none */
    record Standing(Account.Status status, @Nullable AiChoice aiChoice) {}
}
