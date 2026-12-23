package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.event.OutlineDocumentsErasedEvent;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases what the reviews of Outline documents found, in the transaction in which an admin removes the documents'
 * collection. A document that was only deleted in Outline keeps its results, because a tombstone is not an erasure
 * (ADR 0094). A result about other work that quotes a document stays: it is about that work.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RemovedDocumentErasure {
    private final DerivedResultEraser eraser;
    private final ConversationContextLocks context;

    /** It runs before the listeners of the conversations: the reviews come before the conversation rows. */
    @EventListener
    @Order(0)
    @Transactional(propagation = Propagation.MANDATORY)
    public void outlineDocumentsErased(OutlineDocumentsErasedEvent erased) {
        if (!erased.removed() || erased.documentIds().isEmpty()) return;
        context.exclude(List.of(erased.workspaceId()));
        eraser.erase(erased.workspaceId(), ErasedWork.DOCUMENTS.from(erased.documentIds()));
    }
}
