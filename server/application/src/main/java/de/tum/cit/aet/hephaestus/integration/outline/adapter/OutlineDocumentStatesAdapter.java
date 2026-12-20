package de.tum.cit.aet.hephaestus.integration.outline.adapter;

import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.OutlineDocumentStates;
import java.util.Collection;
import java.util.Set;
import org.springframework.stereotype.Component;

/** The mirror's view of which documents still hold their words. It exists while Outline is off too: then none do. */
@Component
class OutlineDocumentStatesAdapter implements OutlineDocumentStates {
    private final OutlineDocumentRepository documents;

    OutlineDocumentStatesAdapter(OutlineDocumentRepository documents) {
        this.documents = documents;
    }

    @Override
    public Set<Long> live(long workspaceId, Collection<Long> documentIds) {
        if (documentIds.isEmpty()) return Set.of();
        return Set.copyOf(documents.findLiveIds(workspaceId, documentIds.toArray(Long[]::new)));
    }
}
