package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAgentProperties;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAnchors;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.exception.ConversationRefusedException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * A question that the developer asks in the app, as {@code SlackConversationService} takes one asked in Slack: it
 * refuses a message that is too long or a developer whom Hephaestus declines now, places the question in the main
 * conversation or in the thread of one of the developer's messages, and queues its turn.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AppConversationQuestions {

    private final ConversationAgentProperties properties;
    private final ConversationAdmission admission;
    private final ConversationService conversations;
    private final ConversationTimeline timeline;
    private final ConversationTurnService turns;
    private final ConversationAnchors attachments;

    ConversationTurnService.Submission ask(long workspaceId, long account, ConversationTurnRequestDTO request) {
        var requested = request.anchors();
        List<ConversationAnchors.Anchor> asked = requested == null
                ? List.of()
                : requested.stream().map(ConversationTurnAnchorDTO::anchor).toList();
        // A request id is idempotent: a repeat of the same question gets its first submission, never a refusal that the
        // first one caused. The same id for another question is refused before anything is stored.
        Optional<ConversationTurnService.Submission> repeat = timeline.repeat(
                workspaceId,
                account,
                request.parentEntryId(),
                request.requestId().toString(),
                request.text(),
                asked);
        if (repeat.isPresent()) {
            return repeat.get();
        }
        if (request.text().length() > properties.maxPromptChars()) {
            throw new InvalidInputException(
                    "Your message is too long. The maximum is " + properties.maxPromptChars() + " characters.");
        }
        admission.refusal(workspaceId, account).ifPresent(refusal -> {
            throw new ConversationRefusedException(refusal);
        });
        // Before any write, so a refused attachment stores nothing.
        List<ConversationAnchors.Anchor> anchors = attachments.admit(workspaceId, account, asked);
        Conversation main = conversations.findOrCreateMain(workspaceId, account);
        UUID conversationId = main.getId();
        UUID parentEntryId = request.parentEntryId();
        if (parentEntryId != null) {
            timeline.requireOwnedEntry(workspaceId, account, parentEntryId);
            conversationId =
                    conversations.openThread(workspaceId, parentEntryId).getId();
        }
        return turns.submit(
                workspaceId,
                conversationId,
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        request.text(),
                        request.requestId().toString(),
                        null,
                        request.pageContext(),
                        anchors,
                        false));
    }
}
