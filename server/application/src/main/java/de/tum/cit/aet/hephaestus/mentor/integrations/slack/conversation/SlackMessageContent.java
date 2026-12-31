package de.tum.cit.aet.hephaestus.mentor.integrations.slack.conversation;

import com.slack.api.model.Message;
import com.slack.api.model.block.LayoutBlock;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.actions.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.actions.action.ActionCheck;
import de.tum.cit.aet.hephaestus.actions.action.ActionEnded;
import de.tum.cit.aet.hephaestus.actions.action.ActionKind;
import de.tum.cit.aet.hephaestus.actions.action.ActionRef;
import de.tum.cit.aet.hephaestus.actions.action.ActionResult;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.CheckResult;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.actions.action.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter.Finished;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter.Plan;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter.Post;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter.ReadReply;
import de.tum.cit.aet.hephaestus.actions.action.SlackRefusal;
import de.tum.cit.aet.hephaestus.actions.action.Wanted;
import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages.SlackTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel.SlackChannelActivation;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel.SlackConsentAnnouncement;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel.SlackConsentBlocks;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.workspaces.contract.LinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The conversations and channel activations behind Slack messages. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackMessageContent implements SlackMessageAdapter.Owner {
    private @Nullable MentorSlack mentor;

    @Autowired(required = false)
    void mentor(MentorSlack runtime) {
        this.mentor = runtime;
    }

    private final AgentActions actions;
    private final FeedbackCopyLocations locations;
    private final ObjectProvider<SlackMessageService> slack;
    private final ConversationSlackReplies replies;
    private final ConversationSlackMessages messages;
    private final ConversationTurnCompletion completion;
    private final LinkHosts linkHosts;
    private final ObjectMapper mapper;
    private final Workspaces workspaces;
    private final OutboundEgressGuard egressGuard;
    private final SlackReplyRemoval removals;
    private final ObjectProvider<SlackOnboardingService> onboarding;
    private final MessageTeams connections;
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

    /** The DM that holds a found reply. */
    record FoundReply(UUID questionId, String teamId, String channelId) implements RestoreFollowUp.Data {}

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
            var notice = mapper.treeToValue(body, SlackNotice.class);
            return notice.mentor() == null || (mentor != null && mentor.current(workspaceId, notice));
        }
        var payload = replies.payload(body);
        // Nothing takes a person's erasure back.
        if (payload.erased() != null) return true;
        if (payload.removal() != null) return removals.isCurrent(workspaceId, payload.removal());
        // A started reply only reads back behind the fence.
        if (writeStarted) return true;
        var turnId = payload.turnId();
        if (turnId != null) {
            var route = payload.reply();
            return route != null
                    && messages.admitReply(
                            workspaceId,
                            payload.entryId(),
                            turnId,
                            route.team(),
                            route.channel(),
                            this::requireWriteAllowed);
        }
        requireWriteAllowed();
        return true;
    }

    @Override
    public boolean takesBack(JsonNode payload) {
        return replies.payload(payload).takesBack();
    }

    private void requireWriteAllowed() {
        egressGuard.requireDeliveryAllowed("slack.write");
    }

    @Override
    public Plan prepare(ActionAttempt attempt) {
        if (attempt.kind().equals(SlackMessageAdapter.POST)) return answer(attempt);
        if (attempt.kind().equals(SlackMessageAdapter.NOTICE)) return notice(attempt);
        if (attempt.kind().equals(SlackMessageAdapter.CONSENT)) return announcement(attempt);
        throw new IllegalArgumentException(attempt.kind().name());
    }

    private Plan answer(ActionAttempt attempt) {
        var payload = replies.payload(attempt.payload());
        if (payload.erased() != null) return new Finished(removals.erase(attempt, payload.erased()));
        if (payload.removal() != null) return new Finished(removals.execute(attempt, payload.removal()));
        if (slack.getIfAvailable() == null) return new Finished(unavailable(attempt, ActionStopReason.NOT_CONFIGURED));
        // A post without a turn is a retired weekly digest note: it is never sent. A write that already started may
        // have reached Slack, so it ends as uncertain.
        if (payload.turnId() == null)
            return new Finished(
                    attempt.writeStarted()
                            ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                            : new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        var route = payload.reply();
        if (route == null) return new Finished(unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE));
        var destination = new Destination(route.channel(), route.threadTs(), route.sourceTs());
        if (attempt.writeStarted())
            return new ReadReply(
                    pages -> read(
                            attempt,
                            destination,
                            message -> SlackConversationPosts.isPostOf(message, attempt.deliveryKey()),
                            pages),
                    () -> messages.hasQuestion(workspace, payload.entryId()));
        var found = messages.slackTurn(workspace, payload.turnId());
        if (found.isEmpty()) return new Finished(unavailable(attempt, ActionStopReason.WITHDRAWN));
        var turn = found.get();
        // The coverage timestamps belong to the post's Slack conversation.
        if (!route.team().equals(turn.teamId())
                || !route.channel().equals(turn.channelId())
                || !Objects.equals(route.threadTs(), turn.threadTs()))
            return new Finished(unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE));
        if (turn.questionRedacted()) return new Finished(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        if (!turn.turn().getStatus().isTerminal()) return new Finished(new ActionResult.Defer(Duration.ofSeconds(1)));
        if (turn.turn().getStatus() == ConversationTurn.Status.STOPPED)
            return new Finished(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        var reply = reply(turn);
        boolean done = turn.turn().getStatus() == ConversationTurn.Status.DONE;
        // An erasure took the answer back, or the reader can no longer read the only sources it showed. The turn did
        // not fail, so no failure is posted.
        if (done && reply.text().isBlank() && (turn.answerRedacted() || reply.withheld()))
            return new Finished(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        boolean answered = done && !reply.text().isBlank();
        if (answered != (route.kind() == SlackKind.ANSWER))
            return new Finished(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
        String text = answered
                ? reply.text()
                : SlackConversationPosts.failedReply(turn.turn().getError());
        // Only the first answer of a DM or thread names the workspace, so only it reads the name.
        String workspaceName = answered && turn.firstAnswer()
                ? workspaces.find(workspace).map(WorkspaceFacts::displayName).orElse(null)
                : null;
        var footer = answered && turn.answerId() != null
                ? SlackConversationPosts.answerFooter(
                        turn.answerId(), turn.turn().isWithFile(), turn.firstAnswer(), turn.inThread(), workspaceName)
                : List.<LayoutBlock>of();
        var blocks = Stream.concat(
                        SlackConversationPosts.markdown(text, linkHosts.of(workspace)).stream(), footer.stream())
                .toList();
        String fallback = SlackConversationPosts.notification(text)
                + (answered && turn.turn().isWithFile() ? " " + SlackConversationPosts.FILE_NOT_READ : "")
                + (answered && turn.firstAnswer()
                        ? " " + SlackConversationPosts.escape(SlackConversationPosts.aiLabel(workspaceName))
                        : "");
        // In the transaction that admits the send, so that only the attempt that sends records where its reply went: a
        // person's erasure names the reply by it wherever the conversation moves.
        BooleanSupplier recorded = () -> {
            if (!messages.stillShown(workspace, turn)) return false;
            messages.recordDestination(workspace, payload.entryId(), route.team(), route.channel());
            return true;
        };
        var delivery = new SlackPayload(
                route.kind(), attempt.deliveryKey(), answered ? List.of(route.sourceTs()) : List.of(), null);
        var post = new SlackMessageService.Outgoing(
                destination.channelId(),
                destination.threadTs(),
                blocks,
                fallback,
                SlackConversationPosts.metadata(delivery));
        return new Post(
                pages -> read(
                        attempt,
                        destination,
                        message -> SlackConversationPosts.isPostOf(message, delivery.key()),
                        pages),
                false,
                () -> send(attempt, post, recorded));
    }

    private Plan notice(ActionAttempt attempt) {
        long workspaceId = Objects.requireNonNull(attempt.workspaceId());
        var recipient = attempt.nativeRecipient();
        if (recipient == null
                || connections
                        .findActive(workspaceId)
                        .filter(team -> team.teamId().equals(recipient.teamId()))
                        .isEmpty()) return new Finished(unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE));
        var notice = mapper.treeToValue(attempt.payload(), SlackNotice.class);
        // A later answer of Slack can allow the token again. The expiry of the action ends the wait.
        if (notice.mentor() != null
                && !attempt.writeStarted()
                && connections.findUse(workspaceId).tokenRefused())
            return new Finished(new ActionResult.Defer(TOKEN_REFUSED));
        var links = onboarding.getIfAvailable();
        if (notice.linkAccount() && links == null)
            return new Finished(unavailable(attempt, ActionStopReason.NOT_CONFIGURED));
        List<LayoutBlock> blocks = notice.linkAccount() && links != null ? links.linkCtaBlocks() : List.of();
        // Only an earlier notice can be older than the edit that asks for this one.
        String oldestTs = attempt.lookFirst() ? notice.postedAfter() : notice.messageTs();

        return noticePost(
                attempt,
                new Destination(notice.channelId(), notice.threadTs(), oldestTs),
                blocks,
                notice.text(),
                Set.of());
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
                SlackConsentBlocks.announcement(request.forReaders()),
                SlackConsentBlocks.announcementFallbackText(request.forReaders()),
                request.retry() ? activation.announcementKeys(workspace, request) : Set.of());
    }

    private Plan noticePost(
            ActionAttempt attempt,
            Destination destination,
            List<LayoutBlock> blocks,
            String text,
            Set<String> earlierKeys) {
        String key = attempt.deliveryKey();
        if (!key.startsWith("notify:v1:") && !key.startsWith("channel:v1:"))
            return new Finished(unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE));
        var post = new SlackMessageService.Outgoing(
                destination.channelId(),
                destination.threadTs(),
                blocks,
                text,
                SlackConversationPosts.noticeMetadata(key));
        Predicate<Message> matches = message -> SlackConversationPosts.isNoticeOf(message, key)
                || earlierKeys.stream().anyMatch(earlier -> SlackConversationPosts.isNoticeOf(message, earlier));
        return new Post(
                pages -> read(attempt, destination, matches, pages),
                !earlierKeys.isEmpty(),
                () -> send(attempt, post, () -> true));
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
        if (check.kind().equals(SlackMessageAdapter.POST)) return checkReply(check);
        if (check.kind().equals(SlackMessageAdapter.NOTICE)) return checkNotice(check);
        if (check.kind().equals(SlackMessageAdapter.CONSENT)) return checkAnnouncement(check);
        throw new IllegalArgumentException(check.kind().name());
    }

    private CheckResult checkReply(ActionCheck check) {
        // The delivery key belongs to the recorded route, even if the developer has since moved to
        // another DM.
        var payload = ActionCheck.decode(() -> replies.payload(check.payload()));
        var route = payload.reply();
        if (route == null) return new CheckResult.Unknown();
        var result = checkHistory(
                check,
                route.team(),
                new Destination(route.channel(), route.threadTs(), route.sourceTs()),
                SlackTs.toInstant(route.sourceTs()),
                message -> SlackConversationPosts.isPostOf(message, check.deliveryKey()));
        return result instanceof CheckResult.Found found
                ? new CheckResult.WithFollowUp(found, new FoundReply(payload.entryId(), route.team(), route.channel()))
                : result;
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

    /**
     * Records where the found reply is, as the admitted send does. The restore lost that record, and the settle clears
     * the payload that holds the route, so a person's erasure could not name the reply after the developer moves to
     * another DM.
     */
    @Override
    public void apply(ActionCheck check, RestoreFollowUp.Data data) {
        var found = (FoundReply) data;
        messages.recordDestination(
                Objects.requireNonNull(check.workspaceId()), found.questionId(), found.teamId(), found.channelId());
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

    private ActionResult send(ActionAttempt attempt, SlackMessageService.Outgoing post, BooleanSupplier proof) {
        var client = slack.getIfAvailable();
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        if (client == null) return notConnected(attempt, workspace);
        try {
            var posted =
                    client.postAdmitted(workspace, post, () -> attempt.fence().beginWrite(proof));
            return new Receipt(posted.channelId(), posted.ts(), null).confirmed(mapper);
        } catch (SlackSendException failed) {
            if ("not_admitted".equals(failed.slackError())) return new ActionResult.Abandoned();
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

    private SlackConversationPosts.Reply reply(SlackTurn turn) {
        return SlackConversationPosts.reply(
                turn.messages(), linkHosts.of(turn.turn().getWorkspaceId()));
    }

    @Override
    public void hold(ActionRef action) {
        if (action.kind().equals(SlackMessageAdapter.NOTICE)) return;
        if (action.kind().equals(SlackMessageAdapter.CONSENT)) {
            activation.hold(
                    Objects.requireNonNull(action.workspaceId()),
                    SlackConsentAnnouncement.requestId(action.idempotencyKey()));
            return;
        }
        messages.holdConversations(
                Objects.requireNonNull(action.workspaceId()),
                List.of(ConversationSlackReplies.entryOf(action.idempotencyKey())));
    }

    /**
     * Provider references and feedback receipts commit only when the action's fenced end commits. A removal says nothing
     * about them.
     */
    @Override
    public void ended(ActionEnded ended) {
        if (ended.wanted() == Wanted.GONE) return;
        if (ended.kind().equals(SlackMessageAdapter.NOTICE)) {
            if (ended.idempotencyKey().contains(":mentor:")) endMentorNotice(ended);
            return;
        }
        if (ended.kind().equals(SlackMessageAdapter.CONSENT)) {
            Long micros = ended.state() == ActionState.DONE && ended.readbackRef() != null
                    ? Long.valueOf(ended.readbackRef())
                    : null;
            activation.ended(
                    Objects.requireNonNull(ended.workspaceId()),
                    SlackConsentAnnouncement.requestId(ended.idempotencyKey()),
                    ended.state(),
                    micros);
            return;
        }
        settle(ended);
        replies.forgetRedacted(
                Objects.requireNonNull(ended.workspaceId()),
                List.of(ConversationSlackReplies.entryOf(ended.idempotencyKey())));
    }

    /** The delivery key stays with the original account. The subject follows a verified account claim. */
    private void endMentorNotice(ActionEnded ended) {
        long workspace = Objects.requireNonNull(ended.workspaceId());
        var key = ended.idempotencyKey().split(":", -1);
        if (key.length != 8
                || !"slack_notice".equals(key[0])
                || !Long.toString(workspace).equals(key[1])
                || !"mentor".equals(key[5])) throw new IllegalStateException("Invalid mentor notice key");
        var receipt = ended.state() == ActionState.DONE && ended.readbackRef() != null
                ? Receipt.from(mapper, ended.readbackRef())
                : null;
        if (ended.state() == ActionState.DONE || ended.state() == ActionState.UNCERTAIN) {
            var owner = actions.subjectAccount(workspace, ended.id());
            if (owner.isPresent()) {
                locations.keepSlackAnswer(
                        workspace,
                        owner.orElseThrow(),
                        ended.id(),
                        receipt == null
                                ? SlackReplyDeletion.possible(key[2], key[3], key[4])
                                : SlackReplyDeletion.locator(
                                        key[2],
                                        receipt.channelId(),
                                        receipt.ts(),
                                        ended.id().toString()));
            }
        }
        if (mentor != null) mentor.ended(ended, key[7], receipt != null);
    }

    private void settle(ActionEnded ended) {
        long workspace = Objects.requireNonNull(ended.workspaceId());
        UUID entry = ConversationSlackReplies.entryOf(ended.idempotencyKey());
        Receipt receipt = ended.state() == ActionState.DONE && ended.readbackRef() != null
                ? Receipt.from(mapper, ended.readbackRef())
                : null;
        messages.turnForQuestion(workspace, entry).ifPresent(turn -> {
            if (turn.getStatus() != ConversationTurn.Status.DONE) return;
            if (receipt != null) {
                var delivered = messages.slackTurn(workspace, turn.getId());
                // An answer redacted since the post is still in Slack, and the reply can no longer tell what it showed.
                if (delivered.isEmpty() || delivered.get().answerRedacted()) {
                    UUID taken = turn.getId();
                    messages.linkTakenBack(workspace, taken, receipt.ts());
                    return;
                }
                var answer = delivered.get();
                if (answer.answerId() != null) messages.link(workspace, answer.answerId(), receipt.ts());
            } else if (ended.state() != ActionState.UNCERTAIN) {
                if (ended.state() != ActionState.DONE) messages.forgetDestination(workspace, entry);
                if (ended.reason() == ActionStopReason.SILENCED) completion.recordSilenced(workspace, turn.getId());
            }
        });
    }
}
