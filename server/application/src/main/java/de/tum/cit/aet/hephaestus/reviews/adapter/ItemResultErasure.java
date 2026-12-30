package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases what the reviews of the erased items found. An item that was only deleted at its tool keeps its results,
 * because a tombstone is not an erasure (ADR 0094), but no later attempt reads the work that a review recorded of it.
 * The results of an item that is too old go, but the answers that showed feedback from them stay. A result about other
 * work that quotes an erased item stays: it is about that work.
 */
@Component
@ConditionalOnServerRole
@Order(1) // Before the Mentor: the reviews come before the conversation rows.
@RequiredArgsConstructor
class ItemResultErasure implements ItemErasure {
    private final DerivedResultEraser eraser;
    private final ConversationContextLocks context;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(long workspaceId, ItemKind kind, Collection<Long> sourceIds, Reason reason) {
        erase(workspaceId, ErasedWork.of(kind, sourceIds), reason);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseDocuments(WorkspaceConnectionRef source, Collection<Long> sourceIds, Reason reason) {
        erase(source.workspaceId(), ErasedWork.documents(source, sourceIds), reason);
    }

    private void erase(long workspaceId, ErasedWork work, Reason reason) {
        switch (reason) {
            case DELETED_AT_TOOL -> eraser.forgetCapturedWork(workspaceId, work);
            case REMOVED_HERE -> {
                context.exclude(List.of(workspaceId));
                eraser.erase(workspaceId, work);
            }
            case TOO_OLD -> eraser.expire(workspaceId, work);
        }
    }
}
