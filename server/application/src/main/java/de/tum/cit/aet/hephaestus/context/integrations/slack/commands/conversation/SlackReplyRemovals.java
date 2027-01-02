package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScope;
import de.tum.cit.aet.hephaestus.context.commands.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.Wanted;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Asks the outbox to take an answer out of Slack. {@link SlackReplyRemoval} carries it out. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackReplyRemovals {
    private static final Set<ActionState> ENDED =
            Set.of(ActionState.DONE, ActionState.UNCERTAIN, ActionState.FAILED, ActionState.CANCELLED);

    /** Enough attempts at the longest backoff to last until the removal for a person's erasure expires. */
    private static final int MAX_ERASURE_ATTEMPTS = 1_000;

    private static final String REPLY = "slack_reply:";

    public record Payload(String erased) {
        @Override
        public String toString() {
            return "Slack reply removal";
        }
    }

    private final ActionRevisions revisions;
    private final ObjectMapper mapper;

    public static String replyKey(UUID id) {
        return REPLY + id;
    }

    /** The question that a removal names. */
    static UUID entryOf(String idempotencyKey) {
        return UUID.fromString(idempotencyKey.substring(idempotencyKey.indexOf(':') + 1));
    }

    public Payload payload(JsonNode payload) {
        return mapper.treeToValue(payload, Payload.class);
    }

    /**
     * Takes an answer out of Slack for a person's erasure, until {@code expiresAt}. The action names no account, so it
     * stays when the account goes.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseReply(long workspaceId, UUID questionId, String locator, Instant expiresAt) {
        String key = replyKey(questionId);
        revisions.enqueueAgain(
                new ActionRequest(
                        SlackMessageAdapter.REMOVE,
                        workspaceId,
                        key,
                        key,
                        key,
                        mapper.valueToTree(new Payload(locator)),
                        null,
                        MAX_ERASURE_ATTEMPTS,
                        expiresAt,
                        null,
                        RestoreScope.NotNeeded.INSTANCE,
                        Wanted.GONE,
                        null),
                Duration.ZERO,
                ENDED);
    }
}
