package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** The results that an active erasure froze, for a read that holds them and the freeze in one snapshot. */
public interface PersonResultSuppression {
    /**
     * As {@link PersonProcessingSuppression#suppressedResults}, read in the caller's transaction. A fresh transaction
     * can see an erasure that finished after the caller's snapshot: its freeze is gone, and the snapshot still holds
     * what it deleted. Requires a transaction, at REPEATABLE READ when it
     * read content before this call.
     */
    Set<UUID> suppressedResultsInSnapshot(Collection<UUID> resultIds);
}
