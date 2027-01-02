package de.tum.cit.aet.hephaestus.plans.goals;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** A goal that the person removed. It stays removed after a retry, a late call of Hephaestus and a restore. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@ErasesColumns("plan_goal.account_id")
@RequiredArgsConstructor
@Transactional
public class GoalRemovals implements RestoredRecordDeletions {
    private final GoalRepository goals;
    private final OwnerScope owners;
    private final PrivacyJournal journal;

    public void record(UUID id) {
        journal.record(id, PrivacyJournalKind.RECORD_DELETED, fact(id));
    }

    /** Whether the journal has the deletion, so that a lost answer or a pending journal write can be sent again. */
    public boolean contains(UUID id) {
        return journal.confirmIfRecorded(id, PrivacyJournalKind.RECORD_DELETED, fact(id));
    }

    private static Map<String, Object> fact(UUID id) {
        return Map.of("recordId", id);
    }

    /** Deletes the goals in the transaction that ends the account. */
    public void eraseAccount(long accountId) {
        owners.ofJob(accountId);
        goals.lockOwner(accountId);
        goals.deleteAll(goals.findByAccountIdOrderByCreatedAtAscIdAsc(accountId));
    }

    /** A backup can bring back what the person removed. */
    @Override
    public void deleteAgain(long accountId, Set<UUID> recordIds) {
        owners.ofJob(accountId);
        goals.lockOwner(accountId);
        goals.deleteAll(goals.findByAccountIdOrderByCreatedAtAscIdAsc(accountId).stream()
                .filter(one -> recordIds.contains(one.getId()))
                .toList());
    }
}
