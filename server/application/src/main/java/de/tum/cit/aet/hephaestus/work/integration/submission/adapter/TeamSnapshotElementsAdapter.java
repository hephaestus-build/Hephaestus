package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSnapshotElements;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamSnapshotElementsAdapter implements TeamSnapshotElements {

    private final TeamSnapshotElementsRepository elements;

    @Override
    @Transactional(readOnly = true)
    public Map<ElementRef, Located> locate(long workspaceId, UUID teamId, Collection<ElementRef> wanted) {
        if (wanted.isEmpty()) return Map.of();
        var refs = wanted.stream().distinct().toList();
        return elements
                .findIn(
                        workspaceId,
                        teamId,
                        refs.stream().map(ElementRef::snapshotId).toArray(UUID[]::new),
                        refs.stream().map(ElementRef::elementId).toArray(String[]::new))
                .stream()
                .collect(Collectors.toUnmodifiableMap(
                        row -> new ElementRef(row.snapshotId(), row.elementId()),
                        row -> new Located(row.versionId(), row.label())));
    }
}
