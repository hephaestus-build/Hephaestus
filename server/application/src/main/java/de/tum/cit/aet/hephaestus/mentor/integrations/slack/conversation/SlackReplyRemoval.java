package de.tum.cit.aet.hephaestus.mentor.integrations.slack.conversation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.actions.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.actions.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.actions.action.ActionResult;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.actions.action.SlackRefusal;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies.Removal;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Takes the reply to a deleted question, or a reply that a person's erasure froze, out of Slack. The delete is
 * idempotent, so an attempt never reads back first: Slack answers {@code message_not_found} for a message that an
 * earlier attempt deleted. Only a reply whose timestamp nobody knows is looked for, by the delivery key in its metadata.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackReplyRemoval {
    /** Both are absent when Slack is off on this server: then no reply can be deleted here. */
    private final ObjectProvider<SlackReplyDeletion> deletion;

    private final ObjectProvider<SlackMessageService> slack;
    private final ObjectProvider<SlackNoticeActions> notices;
    private final MessageTeams teams;
    private final ErasureReplyRecord erasures;
    private final MeterRegistry meters;

    /**
     * A disconnect erases the questions that nobody deleted, and the event of that erasure can run after the next
     * connect. So a question that was erased before the current connection became active deletes nothing.
     */
    boolean isCurrent(long workspaceId, Removal removal) {
        return teams.findActive(workspaceId)
                .map(MessageTeam::since)
                .filter(removal.questionDeletedAt()::isBefore)
                .isEmpty();
    }

    ActionResult execute(ActionAttempt attempt, Removal removal) {
        var port = deletion.getIfAvailable();
        var client = slack.getIfAvailable();
        if (port == null || client == null) return new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED);
        if (removal.ts() != null) return delete(attempt, port, removal, removal.ts());
        var mentor = notices.stream()
                .flatMap(answers -> answers
                        .deletedAnswer(
                                Objects.requireNonNull(attempt.workspaceId()),
                                ConversationSlackReplies.entryOf(attempt.idempotencyKey()),
                                removal)
                        .stream())
                .findFirst()
                .orElse(null);
        if (mentor == null) return findAndDelete(attempt, port, client, removal, attempt.deliveryKey());
        // Before its send ends, a look into the direct message can miss it.
        if (mentor.running()) return new ActionResult.Defer(SlackMessageAdapter.REREAD);
        if (mentor.ts() != null)
            return removal.reaches(mentor.ts())
                    ? delete(attempt, port, removal, mentor.ts())
                    : new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        return mentor.state() == ActionState.UNCERTAIN
                ? findAndDelete(attempt, port, client, removal, mentor.deliveryKey())
                : new ActionResult.Done(null);
    }

    private static ActionResult findAndDelete(
            ActionAttempt attempt,
            SlackReplyDeletion port,
            SlackMessageService client,
            Removal removal,
            String deliveryKey) {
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
                    message -> SlackConversationPosts.isPostOf(message, deliveryKey));
        } catch (SlackSendException unreadable) {
            if (unreadable.isNotConnected()) return new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE);
            // Under a strict limit no attempt reads the whole history, so here a wait spends an attempt.
            return new ActionResult.Retry(unreadable.retryAfter(ActionExecutor.backoff(attempt.attempt())));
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
                    default -> new SlackRefusal(refused.code()).end(attempt);
                };
            // The fence refused: another holder owns the action now, or the outbox withdraws it.
            case SlackReplyDeletion.Outcome.Transient refused
            when "not_admitted".equals(refused.code()) -> new ActionResult.Abandoned();
            case SlackReplyDeletion.Outcome.Transient refused -> notNow(attempt, refused.retryAfter());
        };
    }

    /**
     * For a person's erasure, which waits for the end. So a connection that may come back is waited for, and each answer
     * goes on the erasure and into the metric.
     */
    ActionResult erase(ActionAttempt attempt, String locator) {
        var port = deletion.getIfAvailable();
        if (port == null)
            return answered(
                    attempt,
                    "not_configured",
                    "not_configured",
                    new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED));
        var outcome = port.delete(
                Objects.requireNonNull(attempt.workspaceId()),
                locator,
                () -> attempt.fence().beginWrite());
        return switch (outcome) {
            case SlackReplyDeletion.Outcome.Deleted _ -> {
                count("deleted", "none");
                yield new ActionResult.Done(null);
            }
            case SlackReplyDeletion.Outcome.AlreadyGone _ -> {
                count("already_gone", "none");
                yield new ActionResult.Done(null);
            }
            case SlackReplyDeletion.Outcome.NotDeletable refused ->
                switch (refused.code()) {
                    // Slack does not show the message where the locator looks, which does not prove it gone.
                    case "channel_not_found", "message_not_found" ->
                        answered(
                                attempt,
                                "not_confirmed_gone",
                                refused.code(),
                                new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
                    case "no_active_slack_connection", "credential_unreadable" ->
                        answered(attempt, "transient", refused.code(), notNow(attempt, null));
                    default ->
                        answered(
                                attempt,
                                "not_deletable",
                                refused.code(),
                                new SlackRefusal(refused.code()).end(attempt));
                };
            // The fence refused: another holder owns the action now, or its last time passed.
            case SlackReplyDeletion.Outcome.Transient refused
            when "not_admitted".equals(refused.code()) -> new ActionResult.Abandoned();
            case SlackReplyDeletion.Outcome.Transient refused ->
                answered(attempt, "transient", refused.code(), notNow(attempt, refused.retryAfter()));
        };
    }

    private ActionResult answered(ActionAttempt attempt, String outcome, String code, ActionResult result) {
        String known = SlackReplyDeleteCodes.of(code);
        erasures.note(
                Objects.requireNonNull(attempt.workspaceId()),
                ConversationSlackReplies.entryOf(attempt.idempotencyKey()),
                known);
        count(outcome, known);
        return result;
    }

    private void count(String outcome, String code) {
        meters.counter(MentorMetrics.ERASED_REPLY_DELETES, "outcome", outcome, "code", code)
                .increment();
    }

    /** A pace that Slack asks for a delete never spends an attempt. */
    private static ActionResult notNow(ActionAttempt attempt, @Nullable Duration retryAfter) {
        return retryAfter != null
                ? new ActionResult.NotWritten(retryAfter)
                : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
    }
}
