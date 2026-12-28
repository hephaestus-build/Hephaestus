package de.tum.cit.aet.hephaestus.work.outline.status;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.spi.CollectionReadiness;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class OutlineCollectionReadiness implements CollectionReadiness {
    private final OutlineCollectionRepository collections;

    @Override
    public State forConnection(long workspaceId, long connectionId) {
        var selected = collections.findByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                .filter(OutlineCollection::isEnabled)
                .toList();
        return new State(
                !selected.isEmpty(),
                selected.stream().anyMatch(row -> row.getDocumentsSyncedAt() != null),
                selected.stream().anyMatch(row -> row.getLastSyncError() != null));
    }
}
