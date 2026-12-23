package de.tum.cit.aet.hephaestus.delivery.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord.Outcome;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Deletes one of Hephaestus's own Slack replies for a person's erasure (#5447 C1), through {@link SlackReplyDeletion}.
 * The outcome goes on the erasure's reply record, which the erasure reads. Every answer that says "not now" shares one
 * cap: 24 hours from the first attempt. After that the reply is listed for the administrator, never counted as gone.
 * The delete is idempotent, so an attempt never reads back first: Slack answers {@code message_not_found} for a reply that
 * an earlier attempt deleted.
 *
 * <p>The reply to a deleted question has no such record: its action holds the locator, and the outbox counts how it ends.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackReplyDeleteAdapter implements ActionAdapter {
    /** The connection may come back within the cap: a reconnect, or an operator restoring a key. */
    private static final Set<String> NOT_NOW = Set.of("no_active_slack_connection", "credential_unreadable");

    /** Slack does not see the message where the locator looks, which does not prove it gone. */
    private static final Set<String> NOT_SEEN = Set.of("channel_not_found", "message_not_found");

    private static final Set<String> RATE_LIMITED = Set.of("ratelimited", "rate_limited");
    private static final Duration FIRST_WAIT = Duration.ofSeconds(30);
    private static final Duration LONGEST_WAIT = Duration.ofHours(1);

    /** Absent when Slack is off on this server: then no reply can be deleted here. */
    private final ObjectProvider<SlackReplyDeletion> deletion;

    private final ErasureReplyRecord replies;
    private final ObjectMapper mapper;
    private final MeterRegistry meters;

    @Override
    public ActionKind kind() {
        return ActionKind.SLACK_REPLY_DELETE;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(SlackReplyDeletion.Payload.class);
    }

    /** A delete removes Hephaestus's own reply for a person's erasure, which nothing takes back. */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return true;
    }

    /** A person's erasure reaches Slack also while the workspace is not active. */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.ADAPTER_DECIDES;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        var payload = mapper.treeToValue(attempt.payload(), SlackReplyDeletion.Payload.class);
        String answer = payload.locator();
        if (answer != null) return deleteAnswer(attempt, answer);
        UUID reply = Objects.requireNonNull(payload.reply());
        var started = replies.begin(reply);
        // The request completed, or an earlier attempt recorded the outcome.
        if (started.isEmpty()) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        var reached = started.get();
        SlackReplyDeletion port = deletion.getIfAvailable();
        if (port == null) return end(reply, Outcome.NOT_CONFIGURED, "not_configured", ActionStopReason.NOT_CONFIGURED);
        var outcome = port.delete(
                reached.workspaceId(), reached.locator(), () -> attempt.fence().beginWrite());
        return switch (outcome) {
            case SlackReplyDeletion.Outcome.Deleted _ -> done(reply, Outcome.DELETED);
            case SlackReplyDeletion.Outcome.AlreadyGone _ -> done(reply, Outcome.ALREADY_GONE);
            case SlackReplyDeletion.Outcome.NotDeletable refused
            when NOT_SEEN.contains(refused.code()) ->
                end(reply, Outcome.NOT_CONFIRMED_GONE, refused.code(), ActionStopReason.REJECTED);
            case SlackReplyDeletion.Outcome.NotDeletable refused
            when NOT_NOW.contains(refused.code()) -> later(reply, attempt, reached, refused.code(), null);
            case SlackReplyDeletion.Outcome.NotDeletable refused ->
                end(reply, Outcome.NOT_DELETABLE, refused.code(), ActionStopReason.REJECTED);
            // The fence refused: another holder owns the action now, and it records the outcome.
            case SlackReplyDeletion.Outcome.Transient refused
            when "not_admitted".equals(refused.code()) -> new ActionResult.Abandoned();
            case SlackReplyDeletion.Outcome.Transient refused ->
                later(reply, attempt, reached, refused.code(), refused.retryAfter());
        };
    }

    /** Deletes the reply to a deleted question. Without a connection for its team, nothing can delete it. */
    private ActionResult deleteAnswer(ActionAttempt attempt, String locator) {
        SlackReplyDeletion port = deletion.getIfAvailable();
        if (port == null) return new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED);
        var outcome = port.delete(
                Objects.requireNonNull(attempt.workspaceId()),
                locator,
                () -> attempt.fence().beginWrite());
        return switch (outcome) {
            case SlackReplyDeletion.Outcome.Deleted _, SlackReplyDeletion.Outcome.AlreadyGone _ ->
                new ActionResult.Done(null);
            case SlackReplyDeletion.Outcome.NotDeletable refused ->
                switch (refused.code()) {
                    case "no_active_slack_connection" ->
                        new ActionResult.Cancelled(ActionStopReason.RECIPIENT_UNAVAILABLE);
                    case "credential_unreadable" -> notNow(attempt, null);
                    default -> new ActionResult.Failed(ActionStopReason.REJECTED);
                };
            case SlackReplyDeletion.Outcome.Transient refused
            when "not_admitted".equals(refused.code()) -> new ActionResult.Abandoned();
            case SlackReplyDeletion.Outcome.Transient refused -> notNow(attempt, refused.retryAfter());
        };
    }

    /** A pace that Slack asks for never spends an attempt. */
    private static ActionResult notNow(ActionAttempt attempt, @Nullable Duration retryAfter) {
        return retryAfter != null
                ? new ActionResult.Defer(retryAfter)
                : new ActionResult.Retry(ActionExecutor.backoff(attempt.attempt()));
    }

    private ActionResult done(UUID reply, Outcome outcome) {
        replies.settle(reply, outcome, null);
        count(outcome.name().toLowerCase(Locale.ROOT), "none");
        return new ActionResult.Done(outcome.name().toLowerCase(Locale.ROOT));
    }

    private ActionResult end(UUID reply, Outcome outcome, String code, ActionStopReason reason) {
        replies.settle(reply, outcome, SlackReplyDeleteCodes.of(code));
        count(outcome.name().toLowerCase(Locale.ROOT), SlackReplyDeleteCodes.of(code));
        return new ActionResult.Failed(reason);
    }

    /**
     * Not now. The next attempt waits for Slack's {@code retryAfter} or the backoff, never past the cap; at the cap the
     * reply is listed for the administrator.
     */
    private ActionResult later(
            UUID reply,
            ActionAttempt attempt,
            ErasureReplyRecord.Attempt reached,
            String code,
            @Nullable Duration retryAfter) {
        String known = SlackReplyDeleteCodes.of(code);
        if (!reached.now().isBefore(reached.deadline()))
            return end(reply, Outcome.DELETE_RETRY_EXHAUSTED, code, ActionStopReason.ATTEMPTS_EXHAUSTED);
        replies.note(reply, known);
        count("transient", known);
        boolean rateLimited = retryAfter != null || RATE_LIMITED.contains(code);
        Duration wait = retryAfter != null ? retryAfter : backoff(attempt.attempt());
        Duration left = Duration.between(reached.now(), reached.deadline());
        if (wait.compareTo(left) > 0) wait = left;
        if (wait.isNegative() || wait.isZero()) wait = Duration.ofSeconds(1);
        // A pace never spends an attempt; the cap still ends it.
        return rateLimited ? new ActionResult.Defer(wait) : new ActionResult.Retry(wait);
    }

    /** 30 s, doubling, at most an hour. */
    private static Duration backoff(int attempt) {
        int doublings = Math.min(Math.max(attempt - 1, 0), 7);
        Duration wait = FIRST_WAIT.multipliedBy(1L << doublings);
        return wait.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : wait;
    }

    private void count(String outcome, String code) {
        meters.counter(CoreMetrics.PERSON_DATA_SLACK_REPLY_DELETES, "outcome", outcome, "code", code)
                .increment();
    }

    /** An action that ended without an outcome still gives its reply one, so the erasure never waits for it forever. */
    @Override
    public void ended(ActionEnded ended) {
        if (!ended.idempotencyKey().startsWith(SlackReplyDeleteQueue.KEY_PREFIX)) return;
        UUID reply = UUID.fromString(ended.idempotencyKey().substring(SlackReplyDeleteQueue.KEY_PREFIX.length()));
        Outcome outcome = ended.state() == ActionState.DONE
                ? Outcome.DELETED
                : ended.state() == ActionState.UNCERTAIN
                        ? Outcome.NOT_CONFIRMED_GONE
                        : ended.reason() == ActionStopReason.ATTEMPTS_EXHAUSTED
                                ? Outcome.DELETE_RETRY_EXHAUSTED
                                : ended.reason() == ActionStopReason.NOT_CONFIGURED
                                        ? Outcome.NOT_CONFIGURED
                                        : Outcome.NOT_DELETABLE;
        replies.ended(reply, outcome);
    }
}
