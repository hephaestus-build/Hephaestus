package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PendingAnswerRedactions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.export.MentorContent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Raw tool results can contain other people's data and stay out under Art. 15(4). Redacted messages stay out too.
 * A message that a remaining step of another person's active erasure will redact stays out, as that redaction will leave
 * it out (#5622, #5668): an answer that showed or claimed feedback about that person, an answer derived from one, and an
 * answer after a tool result that can copy that person's data in a workspace that the erasure selected.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConversationExportAdapter implements MentorContent {
    private final ConversationEntryRepository entries;
    private final PendingAnswerRedactions pending;

    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        return List.of(new Section(PortableField.CONVERSATION_MESSAGES, mapper.valueToTree(messages(accountId))));
    }

    public List<Message> messages(long accountId) {
        var own = entries.findOwnMessages(accountId);
        var frozen = pending.pendingAmong(
                accountId,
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

    /** @param author {@code USER} for the account's own words, {@code ANSWER} for a reply, {@code DIGEST} for a digest */
    public record Message(
            String workspace,
            UUID conversationId,
            String surface,
            String author,
            String text,
            Instant writtenAt,
            @Nullable Instant editedAt) {}
}
