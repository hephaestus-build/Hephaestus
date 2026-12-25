package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies.Removal;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Takes the reply to a deleted question out of Slack. The delete is idempotent, so an attempt never reads back first:
 * Slack answers {@code message_not_found} for a message that an earlier attempt deleted. Only a reply whose timestamp
 * nobody knows is looked for, by the delivery key in its metadata.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackReplyRemoval {
    /** Both are absent when Slack is off on this server: then no reply can be deleted here. */
    private final ObjectProvider<SlackReplyDeletion> deletion;

    private final ObjectProvider<SlackMessageService> slack;
    private final ConnectionQueries connections;

    /**
     * A disconnect erases the questions that nobody deleted, and the event of that erasure can run after the next
     * connect. So a question that was erased before the current connection became active deletes nothing.
     */
    boolean isCurrent(long workspaceId, Removal removal) {
        return connections
                .activeSince(workspaceId, IntegrationKind.SLACK)
                .filter(removal.questionDeletedAt()::isBefore)
                .isEmpty();
    }

    ActionResult execute(ActionAttempt attempt, Removal removal) {
        var port = deletion.getIfAvailable();
        var client = slack.getIfAvailable();
        if (port == null || client == null) return new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED);
        return removal.ts() != null
                ? delete(attempt, port, removal, removal.ts())
                : findAndDelete(attempt, port, client, removal);
    }

    private static ActionResult findAndDelete(
            ActionAttempt attempt, SlackReplyDeletion port, SlackMessageService client, Removal removal) {
        SlackMessageService.Matches found;
        try {
            found = client.readOwnMessages(
                    new SlackMessageService.History(
                            Objects.requireNonNull(attempt.workspaceId()),
                            removal.team(),
                            removal.channel(),
                            removal.threadTs(),
                            removal.after()),
                    ConnectionPurpose.PERSON_ERASURE,
                    message -> SlackConversationPosts.isPostOf(message, attempt.deliveryKey()));
        } catch (SlackSendException unreadable) {
            if (unreadable.isNotConnected()) return new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE);
            // Under a strict limit no attempt reads the whole history, so here a wait spends an attempt.
            var backoff = ActionExecutor.backoff(attempt.attempt());
            var limit = Duration.ofMillis(unreadable.isRateLimited() ? unreadable.retryAfterMillis() : 0);
            return new ActionResult.Retry(limit.compareTo(backoff) > 0 ? limit : backoff);
        } catch (CredentialUnreadableException | MissingCredentialKeyException unreadable) {
            return notNow(attempt, null);
        }
        // Only complete history proves that the reply is not there.
        if (found.ts().isEmpty()) return found.more() ? notNow(attempt, null) : new ActionResult.Done(null);
        List<String> reached = found.ts().stream().filter(removal::reaches).toList();
        if (reached.isEmpty()) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        for (String ts : reached) {
            var deleted = delete(attempt, port, removal, ts);
            if (!(deleted instanceof ActionResult.Done)) return deleted;
        }
        // The rest of the history can hold a second copy.
        return found.more() ? notNow(attempt, null) : new ActionResult.Done(null);
    }

    private static ActionResult delete(ActionAttempt attempt, SlackReplyDeletion port, Removal removal, String ts) {
        UUID question = ConversationSlackReplies.entryOf(attempt.idempotencyKey());
        var outcome = port.delete(
                Objects.requireNonNull(attempt.workspaceId()),
                SlackReplyDeletion.locator(removal.team(), removal.channel(), ts, question.toString()),
                () -> attempt.fence().beginWrite());
        return switch (outcome) {
            case SlackReplyDeletion.Outcome.Deleted _, SlackReplyDeletion.Outcome.AlreadyGone _ ->
                new ActionResult.Done(null);
            case SlackReplyDeletion.Outcome.NotDeletable refused ->
                switch (refused.code()) {
                    // Without a connection for its team, nothing can delete the reply.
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

    /** A pace that Slack asks for a delete never spends an attempt. */
    private static ActionResult notNow(ActionAttempt attempt, @Nullable Duration retryAfter) {
        return retryAfter != null
                ? new ActionResult.NotWritten(retryAfter)
                : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
    }
}
