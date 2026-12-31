package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.actions.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.actions.action.ActionCheck;
import de.tum.cit.aet.hephaestus.actions.action.ActionEnded;
import de.tum.cit.aet.hephaestus.actions.action.ActionKind;
import de.tum.cit.aet.hephaestus.actions.action.ActionRef;
import de.tum.cit.aet.hephaestus.actions.action.ActionResult;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.actions.action.CheckResult;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter.Finished;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter.Plan;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter.Post;
import de.tum.cit.aet.hephaestus.actions.action.SlackRefusal;
import de.tum.cit.aet.hephaestus.actions.action.Wanted;
import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackConsentAnnouncement;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.function.Supplier;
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
    static final String NOTICE_OUTDATED = "NOTICE_OUTDATED";
    private static final Duration TOKEN_REFUSED = Duration.ofMinutes(5);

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
            return notices.mayGo(workspaceId, mapper.treeToValue(body, SlackNotice.class));
        }
        var payload = replies.payload(body);
        // Nothing takes a person's erasure back.
        return payload.removal() == null || removals.isCurrent(workspaceId, payload.removal());
    }

    private void requireWriteAllowed() {
        egressGuard.requireDeliveryAllowed("slack.write");
    }

    @Override
    public Plan prepare(ActionAttempt attempt) {
        if (attempt.kind().equals(SlackMessageAdapter.POST)) return removal(attempt);
        if (attempt.kind().equals(SlackMessageAdapter.NOTICE)) return notice(attempt);
        if (attempt.kind().equals(SlackMessageAdapter.CONSENT)) return announcement(attempt);
        throw new IllegalArgumentException(attempt.kind().name());
    }

    private Plan removal(ActionAttempt attempt) {
        var payload = replies.payload(attempt.payload());
        if (payload.erased() != null) return new Finished(removals.erase(attempt, payload.erased()));
        // An earlier release put its weekly digest under this kind. Nothing sends one now.
        if (payload.removal() == null) return new Finished(unavailable(attempt, ActionStopReason.WITHDRAWN));
        return new Finished(removals.execute(attempt, payload.removal()));
    }

    private Plan notice(ActionAttempt attempt) {
        var notice = mapper.treeToValue(attempt.payload(), SlackNotice.class);
        var refusal = notices.refusal(attempt, notice);
        if (refusal != null) return new Finished(unavailable(attempt, refusal));
        // A later answer of Slack can allow the token again. The expiry of the action ends the wait.
        if (!attempt.writeStarted() && notices.waitsForToken(attempt, notice))
            return new Finished(new ActionResult.Defer(TOKEN_REFUSED));
        // Only an earlier notice can be older than the edit that asks for this one.
        String oldestTs = attempt.lookFirst() ? notice.postedAfter() : notice.messageTs();
        var shown = notices.shown(attempt, notice);
        return noticePost(
                attempt,
                new Destination(notice.channelId(), notice.threadTs(), oldestTs),
                shown,
                Set.of(),
                () -> notices.heldBack(attempt, notice));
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
                request.retry() ? activation.announcementKeys(workspace, request) : Set.of(),
                () -> null);
    }

    private Plan noticePost(
            ActionAttempt attempt,
            Destination destination,
            SlackNoticeContent.Shown shown,
            Set<String> earlierKeys,
            Supplier<@Nullable ActionResult> lastLook) {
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
                pages -> read(attempt, destination, matches, pages),
                !earlierKeys.isEmpty(),
                () -> send(attempt, post, lastLook));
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

    /**
     * @param lastLook what stops the post after its write is marked, or null. A change of the source before this look
     *     stops the post. One after it finds the mark, so the answer is taken out of Slack.
     */
    private ActionResult send(
            ActionAttempt attempt, SlackMessageService.Outgoing post, Supplier<@Nullable ActionResult> lastLook) {
        var client = slack.getIfAvailable();
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        if (client == null) return notConnected(attempt, workspace);
        var stopped = new AtomicReference<@Nullable ActionResult>();
        try {
            var posted = client.postAdmitted(workspace, post, () -> {
                if (!attempt.fence().beginWrite()) return false;
                stopped.set(lastLook.get());
                return stopped.get() == null;
            });
            return new Receipt(posted.channelId(), posted.ts(), null).confirmed(mapper);
        } catch (SlackSendException failed) {
            if ("not_admitted".equals(failed.slackError()))
                return Objects.requireNonNullElseGet(stopped.get(), ActionResult.Abandoned::new);
            if (failed.isNotConnected()) return notConnected(attempt, workspace);
            if ("silent_mode_engaged".equals(failed.slackError()))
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
        if (ended.kind().equals(SlackMessageAdapter.NOTICE)) {
            notices.ended(ended);
            return;
        }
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
