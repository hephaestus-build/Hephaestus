package de.tum.cit.aet.hephaestus.platform.privacy;

import java.util.UUID;

/** The journal must confirm an erasure before the next step can run or the caller can see success. */
public interface ErasureJournal {
    ScopedValue<UUID> ERASURE_REQUEST = ScopedValue.newInstance();

    boolean erasurePending(UUID requestId);

    boolean accountErasurePending(long accountId);

    void pendingErasureReply(UUID requestId);

    void confirmRecoveryErasure(UUID requestId);

    void confirm(UUID entryId);
}
