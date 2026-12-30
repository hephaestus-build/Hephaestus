package de.tum.cit.aet.hephaestus.work.integrations.outline.collection;

import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.spi.FollowedDocuments;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class OutlineFollowedDocuments implements FollowedDocuments {
    private final OutlineDocumentRepository documents;

    @Override
    public boolean follows(long workspaceId, long connectionId, String document) {
        return documents.isFollowed(workspaceId, connectionId, document);
    }
}
