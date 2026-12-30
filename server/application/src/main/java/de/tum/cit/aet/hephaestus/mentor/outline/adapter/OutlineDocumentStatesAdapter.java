package de.tum.cit.aet.hephaestus.mentor.outline.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.OutlineDocumentStates;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Collection;
import java.util.Set;
import org.springframework.stereotype.Component;

/** The mirror's view of which documents still hold their words. It exists while Outline is off too: then none do. */
@Component
class OutlineDocumentStatesAdapter implements OutlineDocumentStates {
    private final OutlineDocumentRepository documents;

    private final Outline sources;

    OutlineDocumentStatesAdapter(OutlineDocumentRepository documents, Outline sources) {
        this.sources = sources;
        this.documents = documents;
    }

    @Override
    public boolean owns(ItemRef item) {
        return IntegrationKind.OUTLINE.name().equals(item.sourceTool());
    }

    @Override
    public Collection<Long> matching(WorkspaceConnectionRef source, Collection<Long> ids) {
        if (!IntegrationKind.OUTLINE.equals(source.kind()) || ids.isEmpty()) return Set.of();
        return documents.idsOnConnection(source.workspaceId(), source.connectionId(), ids.toArray(Long[]::new));
    }

    @Override
    public Collection<Long> stored(WorkspaceConnectionRef source) {
        if (!IntegrationKind.OUTLINE.equals(source.kind())) return Set.of();
        return documents.idsOnConnection(source.workspaceId(), source.connectionId());
    }

    @Override
    public Set<Long> live(long workspaceId, Collection<Long> documentIds) {
        if (documentIds.isEmpty()) return Set.of();
        var active = sources.active(workspaceId).stream()
                .filter(server -> server.active() && server.workspaceId() == workspaceId)
                .map(Outline.Server::connectionId)
                .toArray(Long[]::new);
        return active.length == 0
                ? Set.of()
                : Set.copyOf(documents.findLiveIds(workspaceId, active, documentIds.toArray(Long[]::new)));
    }
}
