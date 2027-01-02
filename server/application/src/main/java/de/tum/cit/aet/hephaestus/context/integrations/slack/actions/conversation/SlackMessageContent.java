package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionCheck;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionEnded;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRef;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionState;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.actions.outbox.CheckResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackMessageAdapter.Finished;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackMessageAdapter.Plan;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackMessageAdapter.Post;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackRefusal;
import de.tum.cit.aet.hephaestus.context.actions.outbox.Wanted;
import de.tum.cit.aet.hephaestus.context.actions.spi.SendPermission;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentAnnouncement;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The notices, removals and channel activations behind Slack messages. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackMessageContent implements SlackMessageAdapter.Owner {
    private final SlackNoticeContent notices;
    private final ObjectProvider<SlackMessageService> slack;
    private final SlackReplyRemovals replies;
    private final ObjectMapper mapper;
    private final Workspaces workspaces;
    private final OutboundEgressGuard egressGuard;
    private final SlackReplyRemoval removals;
    private final SlackChannelActivation activation;
    private final List<SendPermission> permissions;
    private final MessageTeams teams;
    static final String NOTICE_OUTDATED = "NOTICE_OUTDATED";

    /** The recorded address of the first attempt, even if the person has moved to another DM. */
    private record Destination(String channelId, @Nullable String threadTs, String oldestTs) {}

    record Recipient(String teamId, String userId) {}

    record Receipt(String channelId, String ts, @Nullable Recipient recipient) {
        static Receipt from(ObjectMapper mapper, String ref) {
            return mapper.readValue(ref, Receipt.class);
        }

        ActionResult.Done confirmed(ObjectMapper mapper) {
            return new ActionResult.Done(mapper.writeValueAsString(this), ts);
        }
    }

    SlackMessageAdapter adapter(ActionKind kind) {
        return new SlackMessageAdapter(kind, this);
    }

    @Override
    public boolean mayGo(ActionKind kind, long workspaceId, JsonNode body, boolean writeStarted) {
        if (kind.equals(SlackMessageAdapter.CONSENT)) {
            if (writeStarted) return true;
            requireWriteAllowed();
            return activation.holdCurrent(workspaceId, mapper.treeToValue(body, SlackConsentAnnouncement.class));
        }
        if (kind.equals(SlackMessageAdapter.NOTICE)) {
            if (writeStarted) return true;
            requireWriteAllowed();
            return true;
        }
        return kind.equals(SlackMessageAdapter.REMOVE);
    }

    /**
     * A notice is a private message, so it obeys that switch. An announcement tells the readers of a channel that
     * Hephaestus reads it, and it goes out also where Hephaestus takes no part in the conversation.
     */
    @Override
    public @Nullable ActionStopReason switchedOff(ActionKind kind, long workspaceId, JsonNode body) {
        if (!kind.equals(SlackMessageAdapter.NOTICE)) return null;
        var notice = mapper.treeToValue(body, SlackNotice.class);
        if (notice.always()) return null;
        var permit = notice.permit();
        if (permit == null) return ActionStopReason.OFF_MEANWHILE;
        var now = SendPermission.hold(
                permissions, new SendPermission.Message(workspaceId, permit.connectionId(), true, false));
        if (now.off() != null) return now.off().reason();
        return Objects.equals(permit.timesOff(), now.timesOff()) ? null : ActionStopReason.OFF_MEANWHILE;
    }

    @Override
    public boolean paused(long workspaceId) {
        return teams.paused(workspaceId);
    }

    private void requireWriteAllowed() {
        egressGuard.requireDeliveryAllowed("slack.write");
    }

    @Override
    public Plan prepare(ActionAttempt attempt) {
        if (attempt.kind().equals(SlackMessageAdapter.REMOVE)) return removal(attempt);
        if (attempt.kind().equals(SlackMessageAdapter.NOTICE)) return notice(attempt);
        if (attempt.kind().equals(SlackMessageAdapter.CONSENT)) return announcement(attempt);
        throw new IllegalArgumentException(attempt.kind().name());
    }

    private Plan removal(ActionAttempt attempt) {
        return new Finished(
                removals.erase(attempt, replies.payload(attempt.payload()).erased()));
    }

    private Plan notice(ActionAttempt attempt) {
        var notice = mapper.treeToValue(attempt.payload(), SlackNotice.class);
        var refusal = notices.refusal(attempt, notice);
        if (refusal != null) return new Finished(unavailable(attempt, refusal));
        // Only an earlier notice can be older than the edit that asks for this one.
        String oldestTs = attempt.lookFirst() ? notice.postedAfter() : notice.messageTs();
        var shown = notices.shown(notice);
        return noticePost(attempt, new Destination(notice.channelId(), notice.threadTs(), oldestTs), shown, Set.of());
    }

    private Plan announcement(ActionAttempt attempt) {
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        var request = mapper.treeToValue(attempt.payload(), SlackConsentAnnouncement.class);
        if (!activation.isCurrent(workspace, request))
            return new Finished(unavailable(attempt, ActionStopReason.WITHDRAWN));
        var client = slack.getIfAvailable();
        if (client == null) return new Finished(unavailable(attempt, ActionStopReason.NOT_CONFIGURED));
        var lookup = client.lookupConversationDetailed(workspace, request.channelId());
        if (lookup instanceof SlackMessageService.ConversationLookup.Unavailable)
            return new Finished(
                    attempt.writeStarted()
                            ? new ActionResult.Reread(Duration.ofMinutes(1))
                            : new ActionResult.Retry(Duration.ofMinutes(1)));
        if (!(lookup instanceof SlackMessageService.ConversationLookup.Found found)
                || found.info().archived()
                || !found.info().member())
            return new Finished(unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE));

        return noticePost(
                attempt,
                new Destination(request.channelId(), null, request.oldestTs()),
                new SlackNoticeContent.Shown(
                        SlackConsentBlocks.announcement(request.forReaders()),
                        SlackConsentBlocks.announcementFallbackText(request.forReaders())),
                request.retry() ? activation.announcementKeys(workspace, request) : Set.of());
    }

    private Plan noticePost(
            ActionAttempt attempt, Destination destination, SlackNoticeContent.Shown shown, Set<String> earlierKeys) {
        String key = attempt.deliveryKey();
        if (!key.startsWith("notify:v1:") && !key.startsWith("channel:v1:"))
            return new Finished(unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE));
        var post = new SlackMessageService.Outgoing(
                destination.channelId(),
                destination.threadTs(),
                shown.blocks(),
                shown.text(),
                SlackConversationPosts.noticeMetadata(key));
        Predicate<Message> matches = message -> SlackConversationPosts.isNoticeOf(message, key)
                || earlierKeys.stream().anyMatch(earlier -> SlackConversationPosts.isNoticeOf(message, earlier));
        return new Post(
                pages -> read(attempt, destination, matches, pages), !earlierKeys.isEmpty(), () -> send(attempt, post));
    }

    @Override
    public ActionResult confirmAnnouncement(ActionAttempt attempt, ActionResult.Done done) {
        var request = mapper.treeToValue(attempt.payload(), SlackConsentAnnouncement.class);
        if (done.readbackRef() == null) return new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
        String ts = Receipt.from(mapper, done.readbackRef()).ts();
        Long micros = SlackTs.toEpochMicros(ts);
        if (micros == null) return new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
        // The confirmed post can be an earlier one, whose text is out of date. Nothing is read until it is current.
        if (request.retry() || attempt.writeStarted()) {
            var failure = renewNotice(slack.getObject(), attempt, request, ts);
            if (failure != null) return failure;
        }
        return new ActionResult.Done(Long.toString(micros));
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
                            SlackConsentBlocks.announcement(request.forReaders()),
                            SlackConsentBlocks.announcementFallbackText(request.forReaders())),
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
            return new ActionResult.Reread(e.retryAfter(SlackMessageAdapter.REREAD));
        }
    }

    @Override
    public CheckResult check(ActionCheck check) {
        if (check.kind().equals(SlackMessageAdapter.NOTICE)) return checkNotice(check);
        if (check.kind().equals(SlackMessageAdapter.CONSENT)) return checkAnnouncement(check);
        throw new IllegalArgumentException(check.kind().name());
    }

    private CheckResult checkNotice(ActionCheck check) {
        var recipient = check.nativeRecipient();
        String team = recipient == null ? null : recipient.teamId();
        if (team == null) return new CheckResult.Unknown();
        var notice = ActionCheck.decode(() -> mapper.treeToValue(check.payload(), SlackNotice.class));
        return checkHistory(
                check,
                team,
                new Destination(notice.channelId(), notice.threadTs(), notice.postedAfter()),
                SlackTs.toInstant(notice.messageTs()),
                message -> SlackConversationPosts.isNoticeOf(message, check.deliveryKey()));
    }

    private CheckResult checkAnnouncement(ActionCheck check) {
        var request = ActionCheck.decode(() -> mapper.treeToValue(check.payload(), SlackConsentAnnouncement.class));
        var outdated = new AtomicBoolean();
        var result = checkHistory(
                check,
                request.teamId(),
                new Destination(request.channelId(), null, request.oldestTs()),
                request.firstActivation(),
                message -> {
                    if (!SlackConversationPosts.isNoticeOf(message, check.deliveryKey())) return false;
                    if (!SlackConsentBlocks.announcementFallbackText(request.forReaders())
                            .equals(message.getText())) outdated.set(true);
                    return true;
                });
        if (!(result instanceof CheckResult.Found found)) return result;
        // Found enables the channel and reads its history, but a check cannot renew the text. The activation fails, and
        // a workspace admin's retry puts the current text in the channel.
        if (outdated.get()) return new CheckResult.Unprovable(NOTICE_OUTDATED);
        String ref = found.readbackRef();
        Long micros = ref == null
                ? null
                : SlackTs.toEpochMicros(Receipt.from(mapper, ref).ts());
        return micros == null ? new CheckResult.Unknown() : new CheckResult.Found(Long.toString(micros));
    }

    /** Reads one destination. A match proves presence even when more history remains. */
    private CheckResult checkHistory(
            ActionCheck check,
            String team,
            Destination destination,
            @Nullable Instant sourceTime,
            Predicate<Message> matches) {
        Long workspace = check.workspaceId();
        var client = slack.getIfAvailable();
        if (workspace == null || client == null || !DeliveryKeys.isSentWithMessage(check.deliveryKey()))
            return new CheckResult.Unknown();
        try {
            var found = client.readOwnMessages(
                    new SlackMessageService.History(
                            workspace, team, destination.channelId(), destination.threadTs(), destination.oldestTs()),
                    ConnectionPurpose.RESTORE_READBACK,
                    matches);
            if (!found.ts().isEmpty())
                return new CheckResult.Found(mapper.writeValueAsString(
                        new Receipt(destination.channelId(), found.ts().getFirst(), null)));
            return found.more() ? new CheckResult.Unknown() : SlackMessageAdapter.missing(check, sourceTime);
        } catch (SlackSendException | CredentialUnreadableException | MissingCredentialKeyException unreadable) {
            return new CheckResult.Unknown();
        }
    }

    private ActionResult send(ActionAttempt attempt, SlackMessageService.Outgoing post) {
        var client = slack.getIfAvailable();
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        if (client == null) return notConnected(attempt, workspace);
        try {
            var posted = client.postAdmitted(workspace, post, attempt.fence()::beginWrite);
            return new Receipt(posted.channelId(), posted.ts(), null).confirmed(mapper);
        } catch (SlackSendException failed) {
            if ("not_admitted".equals(failed.slackError())) return new ActionResult.Abandoned();
            if (failed.isNotConnected()) return notConnected(attempt, workspace);
            if ("restore_hold".equals(failed.slackError()))
                return new ActionResult.Cancelled(ActionStopReason.SILENCED);
            // Slack accepted no post. A transport failure or invalid receipt leaves the outcome unknown.
            if (failed.isRefusedForNow())
                return new ActionResult.NotWritten(failed.retryAfter(SlackMessageAdapter.REREAD));
            return failed.isOutcomeUnknown()
                    ? new ActionResult.Reread(SlackMessageAdapter.REREAD)
                    : new SlackRefusal(failed.slackError()).end(attempt);
        }
    }

    private @Nullable ActionResult read(
            ActionAttempt attempt, Destination destination, Predicate<Message> matches, int readbackPages) {
        var client = slack.getIfAvailable();
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        if (client == null
                || ((attempt.writeStarted() || attempt.kind().equals(SlackMessageAdapter.CONSENT))
                        && !client.isConnected(workspace))) return notConnected(attempt, workspace);
        try {
            var found = client.readWorkspaceMessages(
                    workspace,
                    destination.channelId(),
                    destination.threadTs(),
                    destination.oldestTs(),
                    matches,
                    readbackPages);
            if (!attempt.lookFirst() && found.ts().size() > 1)
                return new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
            if (!found.ts().isEmpty())
                return new Receipt(destination.channelId(), found.ts().getFirst(), null).confirmed(mapper);
            return found.more() ? new ActionResult.Reread(SlackMessageAdapter.REREAD) : null;
        } catch (SlackSendException unreadable) {
            return new ActionResult.Reread(SlackMessageAdapter.REREAD);
        }
    }

    /** Withheld while the workspace is not active; else the connection is gone, and nobody can receive the post. */
    private ActionResult notConnected(ActionAttempt attempt, long workspace) {
        boolean active =
                workspaces.find(workspace).filter(WorkspaceFacts::active).isPresent();
        return unavailable(
                attempt, active ? ActionStopReason.RECIPIENT_UNAVAILABLE : ActionStopReason.WORKSPACE_INACTIVE);
    }

    /** A lost recipient cannot prove that a previous write was absent. */
    static ActionResult unavailable(ActionAttempt attempt, ActionStopReason reason) {
        return attempt.writeStarted()
                ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                : new ActionResult.Cancelled(reason);
    }

    @Override
    public void hold(ActionRef action) {
        if (action.kind().equals(SlackMessageAdapter.CONSENT))
            activation.hold(
                    Objects.requireNonNull(action.workspaceId()),
                    SlackConsentAnnouncement.requestId(action.idempotencyKey()));
    }

    /** Provider references commit only when the action's fenced end commits. A removal says nothing about them. */
    @Override
    public void ended(ActionEnded ended) {
        if (ended.wanted() == Wanted.GONE) return;
        if (!ended.kind().equals(SlackMessageAdapter.CONSENT)) return;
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
