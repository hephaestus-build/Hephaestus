package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Locks the identities and accounts of an erasure in the caller's transaction. */
public interface ErasureLocks {
    void holdForErasure(List<PersonIdentity> identities);

    boolean lockAccountsAndReadEligibility(long administratorId, @Nullable Long personAccountId);

    @Nullable
    String lockStatus(long accountId);
}
