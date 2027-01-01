package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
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
    private final FindingRepository findings;
    private final EvidenceRepository evidence;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void clear(long workspaceId, Collection<UUID> checkIds) {
        if (checkIds.isEmpty()) return;
        var ids = checkIds.toArray(UUID[]::new);
        findings.clearWords(workspaceId, ids);
        evidence.clearWords(workspaceId, ids);
    }
}
