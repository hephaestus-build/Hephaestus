package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Deletes the answer to a question that its author deleted (#5244). The delete is idempotent, so an attempt never reads
 * back first: Slack answers {@code message_not_found} for a message that an earlier attempt deleted.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackAnswerDeleteAdapter implements ActionAdapter {
    /** Absent when Slack is off on this server: then no answer can be deleted here. */
    private final ObjectProvider<SlackReplyDeletion> deletion;

    private final ConnectionQueries connections;
    private final ObjectMapper mapper;

    @Override
    public ActionKind kind() {
        return ActionKind.SLACK_ANSWER_DELETE;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(ConversationSlackReplies.AnswerDeletion.class);
    }

    /**
     * A disconnect erases the questions that nobody deleted, and the event of that erasure can run after the next
     * connect. So a question that was erased before the current connection became active deletes nothing.
     */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        var deletedAt = deletion(payload).questionDeletedAt();
        return connections
                .activeSince(Objects.requireNonNull(workspaceId), IntegrationKind.SLACK)
                .filter(deletedAt::isBefore)
                .isEmpty();
    }

    /** A person's delete reaches Slack also while the workspace is not active, as their erasure does. */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.ADAPTER_DECIDES;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        SlackReplyDeletion port = deletion.getIfAvailable();
        if (port == null) return new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED);
        var outcome = port.delete(
                Objects.requireNonNull(attempt.workspaceId()),
                deletion(attempt.payload()).locator(),
                () -> attempt.fence().beginWrite());
        return switch (outcome) {
            case SlackReplyDeletion.Outcome.Deleted _, SlackReplyDeletion.Outcome.AlreadyGone _ ->
                new ActionResult.Done(null);
            case SlackReplyDeletion.Outcome.NotDeletable refused ->
                switch (refused.code()) {
                    // Without a connection for its team, nothing can delete the answer.
                    case "no_active_slack_connection" ->
                        new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE);
                    case "credential_unreadable" -> notNow(attempt, null);
                    default -> new ActionResult.Failed(ActionStopReason.REJECTED);
                };
            // The fence refused: another holder owns the action now, or the outbox withdraws it.
            case SlackReplyDeletion.Outcome.Transient refused
            when "not_admitted".equals(refused.code()) -> new ActionResult.Abandoned();
            case SlackReplyDeletion.Outcome.Transient refused -> notNow(attempt, refused.retryAfter());
        };
    }

    private ConversationSlackReplies.AnswerDeletion deletion(JsonNode payload) {
        return mapper.treeToValue(payload, ConversationSlackReplies.AnswerDeletion.class);
    }

    /** A pace that Slack asks for never spends an attempt. */
    private static ActionResult notNow(ActionAttempt attempt, @Nullable Duration retryAfter) {
        return retryAfter != null
                ? new ActionResult.NotWritten(retryAfter)
                : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
    }
}
