package de.tum.cit.aet.hephaestus.reviews.findings;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters.Writers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWriters;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class StoredFindingWriters implements FindingWriters {
    private final FindingWriterRepository rows;

    @Override
    @Transactional(readOnly = true)
    public Writers of(long workspaceId, Collection<UUID> findings) {
        if (findings.isEmpty()) return new Writers(Set.of(), Set.of());
        var keys = rows.identities(workspaceId, findings).stream()
                .map(SourceDependencies::writer)
                .collect(Collectors.toSet());
        return new Writers(keys, rows.accounts(workspaceId, findings));
    }
}
