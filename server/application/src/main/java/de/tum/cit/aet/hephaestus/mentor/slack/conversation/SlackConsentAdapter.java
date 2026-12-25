package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackConsentAnnouncement;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Confirms the public announcement before the domain can enable ingestion. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackConsentAdapter implements ActionAdapter {
    /** The channel holds the announcement, but its text does not describe what this release reads. */
    static final String NOTICE_OUTDATED = "NOTICE_OUTDATED";

    private static final Duration UNTIL_RESUME = Duration.ofMinutes(5);

    private final SlackPostAdapter posts;
    private final SlackChannelActivation activation;
    private final ObjectProvider<SlackMessageService> clients;
    private final ObjectMapper mapper;

    @Override
    public ActionKind kind() {
        return ActionKind.SLACK_CONSENT;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(SlackConsentAnnouncement.class);
    }

    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode body, boolean writeStarted) {
        // A started announcement is read back. The renewal of its text passes its own check.
        if (writeStarted) return true;
        posts.requireWriteAllowed();
        return activation.holdCurrent(
                Objects.requireNonNull(workspaceId), mapper.treeToValue(body, SlackConsentAnnouncement.class));
    }

    /** An end would fail the activation of the channel, so the announcement stays due. */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.WAITS;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        var request = mapper.treeToValue(attempt.payload(), SlackConsentAnnouncement.class);
        if (!activation.isCurrent(workspace, request))
            return SlackPostAdapter.unavailable(attempt, ActionStopReason.WITHDRAWN);
        var client = clients.getIfAvailable();
        if (client == null) return SlackPostAdapter.unavailable(attempt, ActionStopReason.NOT_CONFIGURED);
        var lookup = client.lookupConversationDetailed(workspace, request.channelId());
        if (lookup instanceof SlackMessageService.ConversationLookup.Unavailable)
            return attempt.writeStarted()
                    ? new ActionResult.Reread(Duration.ofMinutes(1))
                    : new ActionResult.Retry(Duration.ofMinutes(1));
        if (!(lookup instanceof SlackMessageService.ConversationLookup.Found found)
                || found.info().archived()
                || !found.info().member())
            return SlackPostAdapter.unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE);
        var result = posts.postNotice(
                attempt,
                new SlackPostAdapter.Post(
                        new SlackPostAdapter.Destination(request.channelId(), null, request.oldestTs(), null),
                        SlackConsentBlocks.activationNotice(),
                        SlackConsentBlocks.activationFallbackText()),
                request.retry() ? activation.announcementKeys(workspace, request.channelId()) : Set.of(),
                20);
        if (result instanceof ActionResult.Done done && done.readbackRef() != null) {
            String ts = timestamp(done.readbackRef());
            Long micros = SlackTs.toEpochMicros(ts);
            if (micros == null) return new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
            // The confirmed post can be an earlier one, whose text is out of date. Nothing is read until it is current.
            if (request.retry() || attempt.writeStarted()) {
                var failure = renewNotice(client, attempt, request, ts);
                if (failure != null) return failure;
            }
            return new ActionResult.Done(Long.toString(micros));
        }
        // The workspace stopped during this attempt, before anything left.
        if (result instanceof ActionResult.Cancelled stopped && stopped.reason() == ActionStopReason.WORKSPACE_INACTIVE)
            return new ActionResult.NotWritten(UNTIL_RESUME);
        return result;
    }

    private @Nullable ActionResult renewNotice(
            SlackMessageService client, ActionAttempt attempt, SlackConsentAnnouncement request, String ts) {
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        var replaced = new AtomicBoolean();
        try {
            client.updateOwnMessage(
                    workspace,
                    request.teamId(),
                    request.channelId(),
                    ts,
                    new SlackMessageService.EphemeralMessage(
                            SlackConsentBlocks.activationNotice(), SlackConsentBlocks.activationFallbackText()),
                    () -> attempt.fence().beginWrite(() -> {
                        replaced.set(!activation.holdCurrent(workspace, request));
                        return !replaced.get();
                    }));
            return null;
        } catch (SlackSendException e) {
            // The post is confirmed, and an activation that is no longer current enables no channel.
            if (replaced.get()) return null;
            if ("not_admitted".equals(e.slackError())) return new ActionResult.Abandoned();
            // The next attempt finds the post again and renews it. No second post follows.
            return new ActionResult.Reread(Duration.ofMillis(Math.max(60_000, e.retryAfterMillis())));
        }
    }

    @Override
    public CheckResult check(ActionCheck check) {
        var request = mapper.treeToValue(check.payload(), SlackConsentAnnouncement.class);
        var outdated = new AtomicBoolean();
        var result = posts.checkHistory(
                check,
                request.teamId(),
                new SlackPostAdapter.Destination(request.channelId(), null, request.oldestTs(), null),
                message -> {
                    if (!SlackConversationPosts.isNoticeOf(message, check.deliveryKey())) return false;
                    if (!SlackConsentBlocks.activationFallbackText().equals(message.getText())) outdated.set(true);
                    return true;
                });
        if (!(result instanceof CheckResult.Found found)) return result;
        // Found enables the channel and reads its history, but a check cannot renew the text. The activation fails, and
        // a workspace admin's retry puts the current text in the channel.
        if (outdated.get()) return new CheckResult.Unprovable(NOTICE_OUTDATED);
        String ref = found.readbackRef();
        Long micros = ref == null ? null : SlackTs.toEpochMicros(timestamp(ref));
        return micros == null ? new CheckResult.Unknown() : new CheckResult.Found(Long.toString(micros));
    }

    private String timestamp(String ref) {
        return mapper.readValue(ref, SlackPostAdapter.Receipt.class).ts();
    }

    @Override
    public void holdOwner(ActionRef action) {
        activation.hold(
                Objects.requireNonNull(action.workspaceId()),
                SlackConsentAnnouncement.requestId(action.idempotencyKey()));
    }

    @Override
    public void ended(ActionEnded ended) {
        Long micros = ended.state() == ActionState.DONE && ended.readbackRef() != null
                ? Long.valueOf(ended.readbackRef())
                : null;
        activation.ended(
                Objects.requireNonNull(ended.workspaceId()),
                SlackConsentAnnouncement.requestId(ended.idempotencyKey()),
                ended.state(),
                micros);
    }
}
