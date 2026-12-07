package de.tum.cit.aet.hephaestus.agent.conversation.web;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorRuntimeProperties;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The writes each conversation mount accepts. A null workspace ID means the personal mount. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConversationCapabilities {

    private final MentorRuntimeProperties mentorRuntime;

    boolean canAsk(@Nullable Long workspaceId) {
        return workspaceId != null || mentorRuntime.appQuestionsEnabled();
    }

    boolean canDeleteConversation(@Nullable Long workspaceId) {
        return workspaceId == null || mentorRuntime.appQuestionsEnabled();
    }
}
