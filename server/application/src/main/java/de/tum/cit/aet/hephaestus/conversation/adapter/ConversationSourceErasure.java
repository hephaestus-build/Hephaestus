package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.conversation.BasisSourceEdge;
import de.tum.cit.aet.hephaestus.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.core.event.OutlineDocumentsErasedEvent;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A source that loses its words takes back what Hephaestus wrote from it: every entry whose attempt read the source
 * ({@link ConversationBasis#entriesThatReadSources}), and every entry derived from those ({@link ConversationRedaction}).
 * It joins the erasing transaction, after the publisher holds every source row that it changes, so a failure rolls the
 * erasure back. It holds the workspace's context fence first ({@link ConversationContextFence}), so it waits for every
 * handoff that binds a source and then sees its rows. It then revokes the workspace's conversation sandboxes, so an
 * attempt still running stores nothing, and a later handoff of one is refused.
 */
@Component
@RequiredArgsConstructor
class ConversationSourceErasure {
    private final ConversationBasis basis;
    private final ConversationRedaction redaction;
    private final ConversationContextChanges changes;
    private final ConversationContextFence fence;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void outlineDocumentsErased(OutlineDocumentsErasedEvent erased) {
        if (erased.documentIds().isEmpty()) return;
        fence.exclude(List.of(erased.workspaceId()));
        redaction.redactWithReaders(basis.entriesThatReadSources(
                erased.workspaceId(), BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT, erased.documentIds()));
        changes.changed(erased.workspaceId());
    }
}
