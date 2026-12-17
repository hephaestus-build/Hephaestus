package de.tum.cit.aet.hephaestus.agent.conversation.web;

import de.tum.cit.aet.hephaestus.agent.conversation.ConversationAgentProperties;
import de.tum.cit.aet.hephaestus.agent.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.agent.conversation.turn.exception.ConversationRefusedException;
import de.tum.cit.aet.hephaestus.conversation.Conversation;
import de.tum.cit.aet.hephaestus.conversation.ConversationAnchors;
import de.tum.cit.aet.hephaestus.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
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
        if (request.text().length() > properties.maxPromptChars()) {
            throw new InvalidInputException(
                    "Your message is too long. The maximum is " + properties.maxPromptChars() + " characters.");
        }
        admission.refusal(workspaceId, account).ifPresent(refusal -> {
            throw new ConversationRefusedException(refusal);
        });
        // Before any write, so a refused attachment stores nothing.
        var requested = request.anchors();
        List<ConversationAnchors.Anchor> anchors = attachments.admit(
                workspaceId,
                account,
                requested == null
                        ? List.of()
                        : requested.stream()
                                .map(ConversationTurnAnchorDTO::anchor)
                                .toList());
        Conversation main = conversations.findOrCreateMain(workspaceId, account);
        UUID conversationId = main.getId();
        UUID parentEntryId = request.parentEntryId();
        if (parentEntryId != null) {
            // A repeat returns its first submission also when the thread takes no new reply any more.
            conversationId = timeline.threadHolding(
                            workspaceId,
                            account,
                            parentEntryId,
                            request.requestId().toString())
                    .orElseGet(() -> {
                        timeline.requireOwnedEntry(workspaceId, account, parentEntryId);
                        return conversations
                                .openThread(workspaceId, parentEntryId)
                                .getId();
                    });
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
                        anchors));
    }
}
