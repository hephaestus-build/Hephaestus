package de.tum.cit.aet.hephaestus.agent.conversation.web;

import de.tum.cit.aet.hephaestus.conversation.ConversationHistoryDeletion;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Deletes a person's whole conversation in a workspace: their app questions there, then today's history of that
 * workspace conversation. The caller holds the person's write scope.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkspaceConversationDeletion {
    private final AppQuestions questions;
    private final ConversationHistoryDeletion history;

    void delete(long workspaceId, long account) {
        var _ = ConversationBusy.orBusy(() -> questions.deleteConversation(account, workspaceId));
        history.deleteConversation(workspaceId, account);
    }
}
