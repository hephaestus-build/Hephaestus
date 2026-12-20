package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.mentor.conversation.BasisSourceEdge;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.workspaces.event.OutlineDocumentsErasedEvent;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
 * handoff that binds a source and then sees its rows. It then revokes the conversations of the accounts whose turns
 * still read a document or whose entries it erased. Every other turn of the workspace runs on.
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
        long workspaceId = erased.workspaceId();
        fence.exclude(List.of(workspaceId));
        Set<Long> accounts = new HashSet<>(redaction.redactWithReaders(basis.entriesThatReadSources(
                workspaceId, BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT, erased.documentIds())));
        accounts.addAll(basis.accountsStillReading(
                workspaceId, BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT, erased.documentIds()));
        // Only these accounts' conversations hold the words: a turn whose build read a document after this commits is
        // refused at its bind (ConversationBasis#bindSources), and every other turn runs on.
        changes.changed(workspaceId, accounts);
    }
}
