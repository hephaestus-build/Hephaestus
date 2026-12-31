package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Erasure recovery forgets a restored goal again as its owner did. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class PersonalGoalRecoveryAdapter implements RestoredRecordDeletions {
    private final OwnerScope owners;
    private final PersonalGoals goals;

    @Override
    @Transactional
    public void deleteAgain(long accountId, Set<UUID> recordIds) {
        owners.ofJob(accountId);
        goals.forgetAgain(accountId, recordIds);
    }
}
