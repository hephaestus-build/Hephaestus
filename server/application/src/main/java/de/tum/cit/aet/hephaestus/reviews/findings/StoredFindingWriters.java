package de.tum.cit.aet.hephaestus.reviews.findings;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters.Writers;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWriters;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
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
        var ids = findings.toArray(UUID[]::new);
        var keys = new HashSet<>(rows.writerKeys(workspaceId, ids));
        rows.copied(workspaceId, ids)
                .forEach(person -> keys.add(SourceDependencies.writer(
                        new PersonIdentity(person.getServerId(), person.getSubject(), person.getTeamId()))));
        return new Writers(keys, rows.writerAccounts(workspaceId, ids));
    }
}
