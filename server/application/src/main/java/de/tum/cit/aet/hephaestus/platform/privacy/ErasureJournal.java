package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The journal must confirm an erasure before the next step can run or the caller can see success. */
public interface ErasureJournal {
    ScopedValue<UUID> ERASURE_REQUEST = ScopedValue.newInstance();

    /** About 34 kB of references fit in one journal row and one line of a recovery manifest. */
    int DIGESTS_PER_FACT = 500;

    /** The first fact owns the admission receipt. Each additional batch carries the same decision and scope. */
    static void recordErasure(
            PrivacyJournal journal,
            UUID entryId,
            PersonScope scope,
            boolean removed,
            boolean unconfirmed,
            List<String> copyDigests) {
        int batch = DIGESTS_PER_FACT;
        for (int from = 0; from == 0 || from < copyDigests.size(); from += batch) {
            Map<String, Object> refs = new HashMap<>();
            if (scope.accountId() != null) refs.put("accountId", scope.accountId());
            refs.put("identities", scope.identities());
            if (removed) refs.put("externalCopiesRemoved", true);
            if (unconfirmed) refs.put("externalCopiesUnconfirmed", true);
            if (!copyDigests.isEmpty())
                refs.put("copyDigests", copyDigests.subList(from, Math.min(from + batch, copyDigests.size())));
            journal.record(from == 0 ? entryId : UUID.randomUUID(), PrivacyJournalKind.PERSON_ERASED, refs);
        }
    }

    boolean erasurePending(UUID requestId);

    boolean accountErasurePending(long accountId);

    void pendingErasureReply(UUID requestId);

    void confirmRecoveryErasure(UUID requestId);

    void confirm(UUID entryId);
}
