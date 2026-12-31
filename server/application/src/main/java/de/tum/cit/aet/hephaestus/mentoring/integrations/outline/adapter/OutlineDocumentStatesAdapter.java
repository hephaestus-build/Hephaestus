package de.tum.cit.aet.hephaestus.mentoring.integrations.outline.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.OutlineDocumentStates;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentProjection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/** The mirror's view of which documents still hold their words. It exists while Outline is off too: then none do. */
@Component
class OutlineDocumentStatesAdapter implements OutlineDocumentStates {
    private final OutlineDocumentRepository documents;

    private final Optional<DocumentProjection> projection;

    OutlineDocumentStatesAdapter(OutlineDocumentRepository documents, Optional<DocumentProjection> projection) {
        this.projection = projection;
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
    public Set<Long> live(long workspaceId, long readerAccountId, Collection<Long> documentIds) {
        if (documentIds.isEmpty()) return Set.of();
        return projection
                .map(reader -> reader.readableIds(workspaceId, readerAccountId, documentIds))
                .orElse(Set.of());
    }
}
