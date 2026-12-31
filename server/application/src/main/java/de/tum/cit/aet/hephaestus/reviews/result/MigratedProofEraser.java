package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.MigratedProofText;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MigratedProofEraser implements MigratedProofText {
    private final SightingRepository sightings;
    private final EvidenceRepository evidence;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void clear(long workspaceId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return;
        var ids = resultIds.toArray(UUID[]::new);
        sightings.clearWords(workspaceId, ids);
        evidence.clearWords(workspaceId, ids);
    }
}
