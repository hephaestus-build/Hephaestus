package de.tum.cit.aet.hephaestus.work.outline.status;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.spi.CollectionReadiness;
import java.util.List;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class OutlineCollectionReadiness implements CollectionReadiness {
    private final Outline documents;
    private final OutlineCollectionRepository collections;

    @Override
    public List<State> active(long workspaceId, Predicate<IntegrationKind> readable) {
        return documents.active(workspaceId).stream()
                .map(server -> readiness(server, readable))
                .toList();
    }

    private State readiness(Outline.Server server, Predicate<IntegrationKind> readable) {
        var selected =
                collections.findByWorkspaceIdAndConnectionId(server.workspaceId(), server.connectionId()).stream()
                        .filter(OutlineCollection::isEnabled)
                        .toList();
        boolean usable = readable.test(IntegrationKind.OUTLINE)
                && documents
                        .access(server.workspaceId())
                        .filter(grant -> grant.connectionId() == server.connectionId())
                        .filter(grant -> documents.accepts(grant, Outline.Check.CURRENT))
                        .isPresent();
        return new State(
                IntegrationKind.OUTLINE,
                usable,
                !selected.isEmpty(),
                selected.stream().anyMatch(row -> row.getDocumentsSyncedAt() != null),
                selected.stream().anyMatch(row -> row.getLastSyncError() != null));
    }
}
