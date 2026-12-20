package de.tum.cit.aet.hephaestus.operations.practices.research;

import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredResearch;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RecoveredResearchPeriods;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The research disclosure writes of a removal, a receipt and a closure, again, with no audit row and no journal fact. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResearchRecoveryAdapter implements RestoredResearch {
    private final RecoveredResearchPeriods periods;
    private final ResearchDisclosureRepository disclosures;
    private final ResearchDisclosureSubjectRepository subjects;

    @Override
    @Transactional
    public boolean restoreRelease(UUID datasetId, long workspaceId, Instant releasedAt) {
        if (disclosures.findByIdForUpdate(datasetId).isPresent()) return true;
        // The application records the release time before the database checks the last day. Allow for UTC midnight.
        periods.reserveThrough(
                workspaceId, releasedAt.atOffset(ZoneOffset.UTC).toLocalDate().plusDays(1));
        return false;
    }

    @Override
    @Transactional
    public void removalOwedAgain(UUID datasetId, String rowKey, String reason, Instant requiredAt) {
        disclosures
                .findByIdForUpdate(datasetId)
                .ifPresent(disclosure -> subjects.requireRemovalAgain(
                        disclosure.getWorkspaceId(), datasetId, rowKey, reason, requiredAt));
    }

    @Override
    @Transactional
    public void removalRecordedAgain(UUID datasetId, List<String> rowKeys, Instant removedAt) {
        disclosures
                .findByIdForUpdate(datasetId)
                .ifPresent(disclosure -> subjects.recordRemoved(
                        disclosure.getWorkspaceId(), datasetId, rowKeys.toArray(String[]::new), removedAt));
    }

    @Override
    @Transactional
    public void mappingErasedAgain(UUID datasetId, String closure, Instant closedAt) {
        disclosures.findByIdForUpdate(datasetId).ifPresent(disclosure -> {
            if (!disclosure.isClosed()) disclosure.close(ResearchDisclosure.Closure.valueOf(closure), closedAt);
            subjects.deleteForDisclosure(disclosure.getWorkspaceId(), datasetId);
        });
    }
}
