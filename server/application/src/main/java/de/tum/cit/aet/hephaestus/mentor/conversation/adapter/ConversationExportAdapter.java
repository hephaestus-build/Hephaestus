package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountConversationExport;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PendingAnswerRedactions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * A message that a remaining step of another person's active erasure will redact stays out, as that redaction will leave
 * it out (#5622, #5668): an answer that showed or claimed feedback about that person, an answer derived from one, and an
 * answer after a tool result that can copy that person's data in a workspace that the erasure selected.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConversationExportAdapter implements AccountConversationExport {
    private final ConversationEntryRepository entries;
    private final PendingAnswerRedactions pending;
    private final AppQuestions questions;

    @Override
    public List<Message> messages(long accountId) {
        var own = entries.findOwnMessages(accountId);
        var frozen = pending.pendingAmong(
                accountId,
                own.stream().map(ConversationEntryRepository.OwnMessage::getId).toList());
        var inWorkspaces = own.stream()
                .filter(m -> !frozen.contains(m.getId()))
                .map(m -> new Message(
                        m.getWorkspace(),
                        m.getConversationId(),
                        m.getSurface(),
                        m.getAuthor(),
                        m.getText(),
                        m.getWrittenAt(),
                        m.getEditedAt()));
        var inPlaces = questions.messages(accountId).stream()
                .map(m -> new Message(
                        m.workspace(),
                        m.conversationId(),
                        m.surface(),
                        m.answer() ? "ANSWER" : "USER",
                        m.text(),
                        m.writtenAt(),
                        null));
        return Stream.concat(inWorkspaces, inPlaces).toList();
    }
}
