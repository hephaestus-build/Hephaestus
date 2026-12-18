package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * The results and trial reports that an active erasure froze, for a read that holds them and the freeze in one
 * snapshot.
 */
public interface PersonResultSuppression {
    /**
     * As {@link PersonProcessingSuppression#suppressedResults}, read in the caller's transaction. A fresh transaction
     * can see an erasure that finished after the caller's snapshot: its freeze is gone, and the snapshot still holds
     * what it deleted. Requires a transaction. A caller that read the content before this call holds both in one
     * snapshot at REPEATABLE READ, or at READ COMMITTED confirms after this call that the content is still stored: an
     * erasure clears what it froze before the freeze ends.
     */
    Set<UUID> suppressedResultsInSnapshot(Collection<UUID> resultIds);

    /**
     * The trials among {@code trialIds} whose report an erasure froze for clearing, from its admission until it
     * completes, also while it stopped and waits to resume, read in the caller's transaction as
     * {@link #suppressedResultsInSnapshot} is. It reads the trial row itself, so it holds after the trial's review jobs
     * are gone.
     */
    Set<UUID> suppressedTrialsInSnapshot(Collection<UUID> trialIds);
}
