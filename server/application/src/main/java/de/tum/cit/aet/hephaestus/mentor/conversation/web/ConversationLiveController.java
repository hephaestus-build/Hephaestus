package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The live stream of the developer's Hephaestus conversation. Hidden from the OpenAPI spec because a stream has no response
 * schema there; its events carry {@code Conversation}, {@code ConversationTurn} and {@code ConversationEntry}, which the
 * spec documents through the conversation routes. See {@link ConversationLiveHub}.
 */
@ConditionalOnServerRole
@ConversationRoute
@ConditionalOnProperty(name = "hephaestus.runtime.url", havingValue = "false", matchIfMissing = true)
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/conversation/events")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@Hidden
public class ConversationLiveController {

    private final ConversationLiveHub hub;

    public ConversationLiveController(ConversationLiveHub hub) {
        this.hub = hub;
    }

    @RateLimitExempt(
            reason = "opens a stream of stored answers; the provider calls on its path belong to the listener that all"
                    + " streams share")
    @GetMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamConversationEvents(WorkspaceContext workspace, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        long accountId = PersonAct.fromPrincipal().requireSelf();
        return hub.subscribe(workspace.id(), accountId, new ConversationEventEmitter(response));
    }
}
