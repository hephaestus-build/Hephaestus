package de.tum.cit.aet.hephaestus.mentoring.conversation.adapter;

import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.basis.SourceKind;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.OutlineDocumentStates;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A document that loses its words takes back what Hephaestus wrote from it: every entry whose attempt read the source
 * ({@link ConversationBasis#entriesThatReadSources}), and every entry derived from those ({@link ConversationRedaction}).
 * It joins the erasing transaction, after Work holds every source row that it changes, so a failure rolls the erasure
 * back. It holds the workspace's context fence first ({@link ConversationContextFence}), so it waits for every
 * handoff that binds a source and then sees its rows. It then revokes the conversations of the accounts whose turns
 * still read a document or whose entries it erased. Every other turn of the workspace runs on. The answers that read an
 * item that is too old stay. When the connection ends, the Mentor's own owner of derived rows calls it
 * instead of Work. After a disconnect, that is a transaction of its own, before Work locks its rows.
 */
@Component
@Order(2) // After Reviews: the reviews come before the conversation rows.
@RequiredArgsConstructor
public class ConversationSourceErasure implements ItemErasure {
    private final ItemIndexService items;
    private final OutlineDocumentStates documents;
    private static final ItemKind THREAD = new ItemKind("chat.thread");

    private final ConversationBasis basis;
    private final ConversationRedaction redaction;
    private final ConversationContextChanges changes;
    private final ConversationContextFence fence;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(long workspaceId, ItemKind kind, Collection<Long> sourceIds, Reason reason) {
        if (reason == Reason.TOO_OLD) return;
        // A channel withdrawal already takes the answers that showed feedback through FeedbackErasure.
        // SlackChannelErasure applies its consent period and replay cutoff to the copying tool results, even
        // when no thread survives. Source ids alone cannot decide which of those answers to remove.
        if (kind.equals(THREAD) && reason == Reason.REMOVED_HERE) return;
        // Refuse unknown sources so a new kind cannot silently keep its answers.
        throw new IllegalArgumentException("Cannot find the answers that read an item of the kind " + kind.value());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseDocuments(WorkspaceConnectionRef source, Collection<Long> ids, Reason reason) {
        if (reason == Reason.TOO_OLD || ids.isEmpty()) return;
        fence.exclude(List.of(source.workspaceId()));
        redact(source, items.documentImports(source, ids), documents.matching(source, ids));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void disconnected(WorkspaceConnectionRef source) {
        redact(source, items.imports(source), documents.stored(source));
    }

    private void redact(WorkspaceConnectionRef source, Collection<Long> itemIds, Collection<Long> mirrorIds) {
        long workspaceId = source.workspaceId();
        if (itemIds.isEmpty() && mirrorIds.isEmpty()) return;
        Set<Long> accounts = new HashSet<>();
        redact(workspaceId, SourceKind.DOCUMENT_ITEM, itemIds, accounts);
        redact(workspaceId, SourceKind.OUTLINE_DOCUMENT, mirrorIds, accounts);
        changes.changed(workspaceId, accounts);
    }

    private void redact(long workspaceId, SourceKind kind, Collection<Long> ids, Set<Long> accounts) {
        if (ids.isEmpty()) return;
        accounts.addAll(redaction.redactWithReaders(basis.entriesThatReadSources(workspaceId, kind, ids)));
        accounts.addAll(basis.accountsStillReading(workspaceId, kind, ids));
    }
}
