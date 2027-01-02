package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation;

import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackRefusal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Removes the reply identified by a person's erasure request. */
@Component
@ConditionalOnServerRole
public class SlackReplyRemoval {
    /** Deletes of Hephaestus's own Slack replies for an erasure, by {@code outcome} and {@code code}. */
    public static final String ERASED_REPLY_DELETES = "person.data.slack.reply.deletes";

    private final ObjectProvider<SlackReplyDeletion> deletion;
    private final MeterRegistry meters;

    SlackReplyRemoval(ObjectProvider<SlackReplyDeletion> deletion, MeterRegistry meters) {
        this.deletion = deletion;
        this.meters = meters;
        // An alert reads the increase of this series. A series that first appears with a count shows no increase.
        meters.counter(ERASED_REPLY_DELETES, "outcome", "transient", "code", "credential_key_missing");
    }

    public ActionResult erase(ActionAttempt attempt, String locator) {
        var port = deletion.getIfAvailable();
        if (port == null)
            return answered(
                    "not_configured", "not_configured", new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED));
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
                                "not_confirmed_gone",
                                refused.code(),
                                new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
                    case "no_active_slack_connection", "credential_unreadable" ->
                        answered("transient", refused.code(), notNow(attempt, null));
                    default -> answered("not_deletable", refused.code(), new SlackRefusal(refused.code()).end(attempt));
                };
            // The fence refused: another holder owns the action now, or its last time passed.
            case SlackReplyDeletion.Outcome.Transient refused
            when "not_admitted".equals(refused.code()) -> new ActionResult.Abandoned();
            case SlackReplyDeletion.Outcome.Transient refused ->
                answered("transient", refused.code(), notNow(attempt, refused.retryAfter()));
        };
    }

    private ActionResult answered(String outcome, String code, ActionResult result) {
        count(outcome, SlackReplyDeleteCodes.of(code));
        return result;
    }

    private void count(String outcome, String code) {
        meters.counter(ERASED_REPLY_DELETES, "outcome", outcome, "code", code).increment();
    }

    /** A pace that Slack asks for a delete never spends an attempt. */
    private static ActionResult notNow(ActionAttempt attempt, @Nullable Duration retryAfter) {
        return retryAfter != null
                ? new ActionResult.NotWritten(retryAfter)
                : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
    }
}
