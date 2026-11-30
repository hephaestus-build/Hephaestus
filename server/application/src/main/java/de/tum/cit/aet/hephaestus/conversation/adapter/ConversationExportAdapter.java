package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountConversationExport;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonFeedbackSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * An answer that showed feedback which another person's active erasure froze stays out, as the redaction that the erasure
 * owes it will leave it out (#5622).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConversationExportAdapter implements AccountConversationExport {
    private final ConversationEntryRepository entries;
    private final PersonFeedbackSuppression suppression;

    @Override
    public List<Message> messages(long accountId) {
        var own = entries.findOwnMessages(accountId);
        var frozen = suppression.suppressedFeedbackAnswers(
                own.stream().map(ConversationEntryRepository.OwnMessage::getId).toList());
        return own.stream()
                .filter(m -> !frozen.contains(m.getId()))
                .map(m -> new Message(
                        m.getWorkspace(),
                        m.getConversationId(),
                        m.getSurface(),
                        m.getAuthor(),
                        m.getText(),
                        m.getWrittenAt(),
                        m.getEditedAt()))
                .toList();
    }
}
