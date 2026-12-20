package de.tum.cit.aet.hephaestus.delivery.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyQueue;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Puts the delete of each frozen reply into the outbox, where {@link SlackReplyDeleteAdapter} runs it (#5447). */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackReplyDeleteQueue implements ErasureReplyQueue {
    static final String KEY_PREFIX = "erasure-reply:";
    static final String LANE_PREFIX = "slack-reply-delete:";
    /** The cap is the 24 hours of the reply record; this only keeps the outbox from ending the action first. */
    private static final int MAX_ATTEMPTS = 1_000;

    private final AgentActions actions;
    private final ObjectMapper mapper;

    /** The payload of a {@link ActionKind#SLACK_REPLY_DELETE} action: the reply record, and nothing about the reply. */
    record Payload(UUID reply) {}

    /** Joins the erasure step, so a step that rolls back leaves no action. The same key returns the action that exists. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID request, UUID reply, long workspaceId) {
        actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.SLACK_REPLY_DELETE,
                workspaceId,
                // One lane per reply: a reply that keeps answering "not now" holds back no other reply's delete, so
                // every reply's 24 h cap runs at once.
                LANE_PREFIX + request + ":" + reply,
                KEY_PREFIX + reply,
                mapper.valueToTree(new Payload(reply)),
                new ActionRequest.Options(null, MAX_ATTEMPTS, null, null, RestoreScope.NotNeeded.INSTANCE)));
    }
}
