package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.status;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.CollectionReadiness;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.function.LongPredicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class OutlineCollectionReadiness implements CollectionReadiness {
    private final Outline documents;
    private final OutlineCollectionRepository collections;

    @Override
    public List<State> active(long workspaceId, LongPredicate readable) {
        return documents.active(workspaceId).stream()
                .map(server -> readiness(server, readable))
                .toList();
    }

    private State readiness(Outline.Server server, LongPredicate readable) {
        var selected =
                collections.findByWorkspaceIdAndConnectionId(server.workspaceId(), server.connectionId()).stream()
                        .filter(OutlineCollection::isEnabled)
                        .toList();
        boolean usable = readable.test(server.connectionId())
                && documents
                        .access(server.workspaceId(), server.connectionId())
                        .filter(grant -> documents.accepts(grant, Outline.Check.CURRENT))
                        .isPresent();
        return new State(
                server.connectionId(),
                usable,
                !selected.isEmpty(),
                selected.stream().anyMatch(row -> row.getDocumentsSyncedAt() != null),
                selected.stream().anyMatch(row -> row.getLastSyncError() != null));
    }
}
