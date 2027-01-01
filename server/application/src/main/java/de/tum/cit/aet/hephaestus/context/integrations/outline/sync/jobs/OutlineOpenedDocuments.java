package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncSourceRequests;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/** The comments and saved versions of a document that a Review or a question opens are read before their turn. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OutlineOpenedDocuments {
    private final OutlineDocumentAccessSync documents;
    private final SyncSourceRequests runs;

    /** Somebody with access opened a document whose lists are not whole. */
    public record Opened(long workspaceId, long connectionId, long id) {}

    /** After the read, because its transaction cannot write. A job that runs now takes the document next. */
    @TransactionalEventListener(fallbackExecution = true)
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void onOpened(Opened document) {
        if (documents.opened(document))
            runs.sourceAdded(new WorkspaceConnectionRef(
                    IntegrationKind.OUTLINE, document.workspaceId(), null, document.connectionId()));
    }
}
