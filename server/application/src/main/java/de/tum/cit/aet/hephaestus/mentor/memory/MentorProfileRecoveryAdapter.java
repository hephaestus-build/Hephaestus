package de.tum.cit.aet.hephaestus.mentor.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Erasure recovery removes a restored part of a profile again as its owner did. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorProfileRecoveryAdapter implements RestoredRecordDeletions {
    private final MentorProfiles profiles;

    @Override
    public void deleteAgain(long accountId, Set<UUID> recordIds) {
        profiles.removeAgain(accountId, recordIds);
    }
}
