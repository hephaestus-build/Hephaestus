package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import com.slack.api.model.Message;
import com.slack.api.model.block.LayoutBlock;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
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
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.SlackPayload;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreFollowUp;
import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackMessages.SlackTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** One completed Slack message per ledger entry, fenced and settled by the outbox executor. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackPostAdapter implements ActionAdapter, RestoreFollowUp {
    /** With more than one page, the read gives up on a Slack limit early enough for the write to start in its lease. */
    private static final int LOOK_PAGES = 2;

    private final ObjectProvider<SlackMessageService> slack;
    private final ConversationSlackReplies replies;
    private final ConversationSlackMessages messages;
    private final ConversationTurnCompletion completion;
    private final ModelLinkHosts linkHosts;
    private final ObjectMapper mapper;
    private final WorkspaceSummaryQuery workspaces;
    private final OutboundEgressGuard egressGuard;
    private final SlackReplyRemoval removals;

    record Recipient(String teamId, String userId) {}

    record Destination(
            String channelId,
            @Nullable String threadTs,
            String oldestTs,
            @Nullable Recipient recipient) {}

    record Post(Destination destination, List<LayoutBlock> blocks, String text) {}

    record Receipt(String channelId, String ts, @Nullable Recipient recipient) {}

    /** The DM that holds a found reply. */
    record FoundReply(UUID questionId, String teamId, String channelId) implements RestoreFollowUp.Data {}

    @Override
    public ActionKind kind() {
        return ActionKind.SLACK_POST;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(ConversationSlackReplies.Payload.class);
    }

    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode body, boolean writeStarted) {
        var payload = replies.payload(body);
        // Nothing takes a person's erasure back.
        if (payload.erased() != null) return true;
        if (payload.removal() != null)
            return removals.isCurrent(Objects.requireNonNull(workspaceId), payload.removal());
        // A started reply only reads back behind the fence.
        if (writeStarted) return true;
        var turnId = payload.turnId();
        if (turnId != null) {
            var route = payload.reply();
            return route != null
                    && messages.admitReply(
                            Objects.requireNonNull(workspaceId),
                            payload.entryId(),
                            turnId,
                            route.team(),
                            route.channel(),
                            this::requireWriteAllowed);
        }
        requireWriteAllowed();
        return true;
    }

    void requireWriteAllowed() {
        egressGuard.requireDeliveryAllowed("slack.write");
    }

    /** A person's delete reaches Slack also while the workspace is not active, as their erasure does. */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return replies.payload(payload).takesBack() ? InactiveWorkspace.ADAPTER_DECIDES : InactiveWorkspace.WITHHELD;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        var payload = replies.payload(attempt.payload());
        if (payload.erased() != null) return removals.erase(attempt, payload.erased());
        if (payload.removal() != null) return removals.execute(attempt, payload.removal());
        if (slack.getIfAvailable() == null) return unavailable(attempt, ActionStopReason.NOT_CONFIGURED);
        // A post without a turn is a retired weekly digest note: it is never sent. A write that already started may
        // have reached Slack, so it ends as uncertain.
        if (payload.turnId() == null)
            return attempt.writeStarted()
                    ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                    : new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        var route = payload.reply();
        if (route == null) return unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE);
        var destination = new Destination(route.channel(), route.threadTs(), route.sourceTs(), null);
        if (attempt.writeStarted()) return readReply(attempt, workspace, payload.entryId(), destination);
        var found = messages.slackTurn(workspace, payload.turnId());
        if (found.isEmpty()) return unavailable(attempt, ActionStopReason.WITHDRAWN);
        var turn = found.get();
        // The coverage timestamps belong to the post's Slack conversation.
        if (!route.team().equals(turn.teamId())
                || !route.channel().equals(turn.channelId())
                || !Objects.equals(route.threadTs(), turn.threadTs()))
            return unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE);
        if (turn.questionRedacted()) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        if (!turn.turn().getStatus().isTerminal()) return new ActionResult.Defer(Duration.ofSeconds(1));
        if (turn.turn().getStatus() == ConversationTurn.Status.STOPPED)
            return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        var reply = reply(turn);
        boolean done = turn.turn().getStatus() == ConversationTurn.Status.DONE;
        // An erasure took the answer back, or the reader can no longer read the only sources it showed. The turn did
        // not fail, so no failure is posted.
        if (done && reply.text().isBlank() && (turn.answerRedacted() || reply.withheld()))
            return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        boolean answered = done && !reply.text().isBlank();
        if (answered != (route.kind() == SlackKind.ANSWER))
            return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        String text = answered
                ? reply.text()
                : SlackConversationPosts.failedReply(turn.turn().getError());
        // Only the first answer of a DM or thread names the workspace, so only it reads the name.
        String workspaceName = answered && turn.firstAnswer()
                ? workspaces
                        .findById(workspace)
                        .map(WorkspaceSummaryQuery.WorkspaceSummary::displayName)
                        .orElse(null)
                : null;
        var footer = answered && turn.answerId() != null
                ? SlackConversationPosts.answerFooter(
                        turn.answerId(), turn.turn().isWithFile(), turn.firstAnswer(), turn.inThread(), workspaceName)
                : List.<LayoutBlock>of();
        var blocks = Stream.concat(
                        SlackConversationPosts.markdown(text, linkHosts.forWorkspace(workspace)).stream(),
                        footer.stream())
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
        return post(attempt, delivery, new Post(destination, blocks, fallback), recorded);
    }

    @Override
    public CheckResult check(ActionCheck check) {
        // The delivery key belongs to the recorded route, even if the developer has since moved to
        // another DM.
        var payload = replies.payload(check.payload());
        var route = payload.reply();
        if (route == null) return new CheckResult.Unknown();
        var result = checkHistory(
                check,
                route.team(),
                new Destination(route.channel(), route.threadTs(), route.sourceTs(), null),
                message -> SlackConversationPosts.isPostOf(message, check.deliveryKey()));
        return result instanceof CheckResult.Found found
                ? new CheckResult.WithFollowUp(found, new FoundReply(payload.entryId(), route.team(), route.channel()))
                : result;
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
    CheckResult checkHistory(ActionCheck check, String team, Destination destination, Predicate<Message> matches) {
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
                        new Receipt(destination.channelId(), found.ts().getFirst(), destination.recipient())));
            return found.more() ? new CheckResult.Unknown() : new CheckResult.Absent();
        } catch (SlackSendException | CredentialUnreadableException | MissingCredentialKeyException unreadable) {
            return new CheckResult.Unknown();
        }
    }

    private ActionResult readReply(ActionAttempt attempt, long workspace, UUID questionId, Destination destination) {
        var client = slack.getIfAvailable();
        if (client == null || !client.isConnected(workspace))
            return unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE);
        var found = readback(
                client,
                workspace,
                destination,
                message -> SlackConversationPosts.isPostOf(message, attempt.deliveryKey()),
                1);
        if (found != null) return found;
        // Only complete history proves absence. A new attempt can send only after fresh admission.
        return messages.hasQuestion(workspace, questionId)
                ? new ActionResult.Absent(ConversationSlackReplies.REREAD, true)
                : new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
    }

    private ActionResult post(ActionAttempt attempt, SlackPayload delivery, Post post, BooleanSupplier admittedProof) {
        return post(
                attempt,
                post,
                SlackConversationPosts.metadata(delivery),
                message -> SlackConversationPosts.isPostOf(message, delivery.key()),
                false,
                1,
                admittedProof);
    }

    /**
     * Posts a notice once under its action's delivery key.
     *
     * @param earlierKeys the keys of earlier actions that can have posted the same notice; when there are any, the
     *     history is read for them before a write
     */
    ActionResult postNotice(ActionAttempt attempt, Post post, Set<String> earlierKeys, int readbackPages) {
        String key = attempt.deliveryKey();
        // A notice carries its action's delivery key: a notify key, or the channel key of the consent announcement.
        if (!key.startsWith("notify:v1:") && !key.startsWith("channel:v1:"))
            return unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE);
        return post(
                attempt,
                post,
                SlackConversationPosts.noticeMetadata(key),
                message -> SlackConversationPosts.isNoticeOf(message, key)
                        || earlierKeys.stream()
                                .anyMatch(earlier -> SlackConversationPosts.isNoticeOf(message, earlier)),
                !earlierKeys.isEmpty(),
                readbackPages,
                () -> true);
    }

    private ActionResult post(
            ActionAttempt attempt,
            Post post,
            Message.Metadata metadata,
            Predicate<Message> matches,
            boolean readBeforeWrite,
            int readbackPages,
            BooleanSupplier admittedProof) {
        var client = slack.getIfAvailable();
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        var destination = post.destination();
        if (client == null || ((attempt.writeStarted() || readBeforeWrite) && !client.isConnected(workspace)))
            return notConnected(attempt, workspace);
        if (attempt.writeStarted()) {
            var found = readback(client, workspace, destination, matches, readbackPages);
            return found == null ? new ActionResult.Failed(ActionStopReason.REJECTED) : found;
        }
        if (readBeforeWrite) {
            var found = readback(client, workspace, destination, matches, readbackPages);
            if (found != null) return found;
        }
        if (attempt.lookFirst()) {
            var found = findEarlier(client, workspace, destination, matches);
            if (found != null) return found;
        }
        try {
            var posted = client.postAdmitted(
                    workspace,
                    new SlackMessageService.Outgoing(
                            destination.channelId(), destination.threadTs(), post.blocks(), post.text(), metadata),
                    () -> attempt.fence().beginWrite(admittedProof));
            return done(new Receipt(posted.channelId(), posted.ts(), destination.recipient()));
        } catch (SlackSendException failed) {
            if ("not_admitted".equals(failed.slackError())) return new ActionResult.Abandoned();
            if (failed.isNotConnected()) return notConnected(attempt, workspace);
            if ("silent_mode_engaged".equals(failed.slackError()))
                return new ActionResult.Cancelled(ActionStopReason.SILENCED);
            // A rate limit means Slack accepted no post. A transport failure or invalid receipt leaves the outcome
            // unknown.
            if (failed.isRateLimited())
                return new ActionResult.NotWritten(Duration.ofMillis(
                        Math.max(ConversationSlackReplies.REREAD.toMillis(), failed.retryAfterMillis())));
            return failed.isOutcomeUnknown()
                    ? new ActionResult.Reread(ConversationSlackReplies.REREAD)
                    : new ActionResult.Failed(ActionStopReason.REJECTED);
        }
    }

    /** The post of an earlier revision; null when Slack does not show one, or gives no answer. */
    private ActionResult.@Nullable Done findEarlier(
            SlackMessageService client, long workspace, Destination destination, Predicate<Message> matches) {
        try {
            var found = client.readWorkspaceMessages(
                    workspace,
                    destination.channelId(),
                    destination.threadTs(),
                    destination.oldestTs(),
                    matches,
                    LOOK_PAGES);
            return found.ts().isEmpty()
                    ? null
                    : done(new Receipt(destination.channelId(), found.ts().getFirst(), destination.recipient()));
        } catch (SlackSendException unreadable) {
            return null;
        }
    }

    private @Nullable ActionResult readback(
            SlackMessageService client,
            long workspace,
            Destination destination,
            Predicate<Message> matches,
            int readbackPages) {
        try {
            var found = client.readWorkspaceMessages(
                    workspace,
                    destination.channelId(),
                    destination.threadTs(),
                    destination.oldestTs(),
                    matches,
                    readbackPages);
            if (found.ts().size() > 1) return new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
            if (!found.ts().isEmpty())
                return done(new Receipt(destination.channelId(), found.ts().getFirst(), destination.recipient()));
            return found.more() ? new ActionResult.Reread(ConversationSlackReplies.REREAD) : null;
        } catch (SlackSendException unreadable) {
            return new ActionResult.Reread(ConversationSlackReplies.REREAD);
        }
    }

    /** Withheld while the workspace is not active; else the connection is gone, and nobody can receive the post. */
    private ActionResult notConnected(ActionAttempt attempt, long workspace) {
        return unavailable(
                attempt,
                workspaceActive(workspace)
                        ? ActionStopReason.RECIPIENT_UNAVAILABLE
                        : ActionStopReason.WORKSPACE_INACTIVE);
    }

    boolean workspaceActive(long workspace) {
        return workspaces
                .findState(workspace)
                .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                .isPresent();
    }

    /** A lost recipient cannot prove that a previous write was absent. */
    static ActionResult unavailable(ActionAttempt attempt, ActionStopReason reason) {
        return attempt.writeStarted()
                ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                : new ActionResult.Cancelled(reason);
    }

    private ActionResult.Done done(Receipt receipt) {
        return new ActionResult.Done(mapper.writeValueAsString(receipt), receipt.ts());
    }

    private SlackConversationPosts.Reply reply(SlackTurn turn) {
        return SlackConversationPosts.reply(
                turn.messages(), linkHosts.forWorkspace(turn.turn().getWorkspaceId()));
    }

    @Override
    public void holdOwner(ActionRef action) {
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
        settle(ended);
        replies.forgetRedacted(
                Objects.requireNonNull(ended.workspaceId()),
                List.of(ConversationSlackReplies.entryOf(ended.idempotencyKey())));
    }

    private void settle(ActionEnded ended) {
        long workspace = Objects.requireNonNull(ended.workspaceId());
        UUID entry = ConversationSlackReplies.entryOf(ended.idempotencyKey());
        Receipt receipt = ended.state() == ActionState.DONE && ended.readbackRef() != null
                ? mapper.readValue(ended.readbackRef(), Receipt.class)
                : null;
        messages.turnForQuestion(workspace, entry).ifPresent(turn -> {
            if (turn.getStatus() != ConversationTurn.Status.DONE) return;
            if (receipt != null) {
                var delivered = messages.slackTurn(workspace, turn.getId());
                // An answer redacted since the post is still in Slack, and the reply can no longer tell what it showed.
                if (delivered.isEmpty() || delivered.get().answerRedacted()) {
                    UUID taken = turn.getId();
                    messages.linkTakenBack(workspace, taken, receipt.ts());
                    completion.recordUncertain(workspace, taken);
                    return;
                }
                var answer = delivered.get();
                var reply = reply(answer);
                if (answer.answerId() != null) messages.link(workspace, answer.answerId(), receipt.ts());
                if (reply.text().isBlank()) {
                    completion.recordDelivery(workspace, turn.getId(), Set.of(), Set.of());
                    return;
                }
                var seen = reply.shownIn(
                        SlackConversationPosts.shownText(reply.text(), linkHosts.forWorkspace(workspace)));
                completion.recordDelivery(workspace, turn.getId(), seen.whole(), seen.partly());
            } else if (ended.state() == ActionState.UNCERTAIN) completion.recordUncertain(workspace, turn.getId());
            else {
                if (ended.state() != ActionState.DONE) messages.forgetDestination(workspace, entry);
                if (ended.reason() == ActionStopReason.SILENCED) completion.recordSilenced(workspace, turn.getId());
                else completion.recordDelivery(workspace, turn.getId(), Set.of(), Set.of());
            }
        });
    }
}
