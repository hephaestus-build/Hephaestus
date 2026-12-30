package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationThreadDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationWorkLinks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongFunction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transaction that reads or changes the signed-in account's conversation, with that account bound as its owner.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConversationRequestScope {
    private final OwnerScope owners;
    private final ConversationWorkLinks work;

    @Transactional(readOnly = true)
    public <T> T read(LongFunction<T> read) {
        return read.apply(owners.fromPrincipal(PersonAct.fromPrincipal()));
    }

    @Transactional
    public <T> T write(LongFunction<T> write) {
        return write.apply(owners.fromPrincipal(PersonAct.fromPrincipal()));
    }

    /**
     * The messages without the work that the person cannot open now. The tools refuse a call in a
     * transaction, so call it after the read.
     */
    public List<ConversationEntryDTO> withOpenWork(long workspaceId, List<ConversationEntryDTO> entries) {
        return work.forReader(workspaceId, PersonAct.fromPrincipal().requireSelf(), entries);
    }

    /** {@link #withOpenWork(long, List)} for one message. */
    public ConversationEntryDTO withOpenWork(long workspaceId, ConversationEntryDTO entry) {
        return withOpenWork(workspaceId, List.of(entry)).getFirst();
    }

    /** {@link #withOpenWork(long, List)} for a page. */
    public CursorPageDTO<ConversationEntryDTO> withOpenWork(
            long workspaceId, CursorPageDTO<ConversationEntryDTO> page) {
        return new CursorPageDTO<>(withOpenWork(workspaceId, page.content()), page.nextCursor());
    }

    /** {@link #withOpenWork(long, List)} for a thread, whose messages are one list for the tools. */
    public ConversationThreadDTO withOpenWork(long workspaceId, ConversationThreadDTO thread) {
        var entries = new ArrayList<>(thread.replies().content());
        entries.addFirst(thread.parent());
        var shown = withOpenWork(workspaceId, entries);
        return new ConversationThreadDTO(
                shown.getFirst(),
                thread.conversationId(),
                new CursorPageDTO<>(
                        shown.subList(1, shown.size()), thread.replies().nextCursor()));
    }
}
