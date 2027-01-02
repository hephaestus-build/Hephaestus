package de.tum.cit.aet.hephaestus.accounts.account.restore;

import java.time.Instant;
import org.springframework.modulith.NamedInterface;

/**
 * What one module holds after a database restore, until an admin decides. The erasure recovery calls each hold in one
 * transaction before the server is ready, so either every hold stands or none does.
 */
@NamedInterface("restore-hold")
public interface RestoreHold {

    /**
     * What a restore holds, in the order in which the recovery calls the holds. The recovery server does not start
     * unless each duty has exactly one implementation.
     */
    enum Duty {
        /** Nothing leaves the instance: the restore hold is on, and each send that the restore left live is checked. */
        SENDS,
        /** A server of an unknown address changes no webhook and no token at a provider. */
        PROVIDER_CHANGES
    }

    Duty duty();

    /**
     * Holds in the caller's transaction. Recovery calls it again at each start.
     *
     * @param restorePoint the time of the backup. A hold of the same point that still stands keeps its
     *     progress.
     */
    void holdAfterRestore(Instant restorePoint);
}
