package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.mentoring.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRejectedException;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.MentorSlack;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationPosts;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackNotice;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackNoticeActions;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.EarlierConnection;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackConversationWrites.Source;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMembershipUnavailableException;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentoring.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Slack ingress of Hephaestus: what the developer does in their DM with the app becomes a change to their Hephaestus
 * conversation. A top-level DM is a question in the main conversation; a reply in a Slack thread is a question in
 * the Hephaestus thread on the thread's parent message.
 *
 * <p>A top-level question finds the developer's main conversation by the developer. A thread reply, an edit, a
 * deletion and a vote need the conversation that this exact Slack DM (team, member, channel) belongs to in the
 * workspace; a Slack message of another workspace or another member never matches.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackConversationService {
    private @Nullable MentorSlack mentor;

    @Autowired(required = false)
    void mentor(MentorSlack runtime) {
        this.mentor = runtime;
    }

    private static final Logger log = LoggerFactory.getLogger(SlackConversationService.class);
    private static final String SUBMISSION_RECEIPT = "slack.conversation.submit";
    private static final String MEMBERSHIP_REPLY_RECEIPT = "slack.conversation.membership-reply";

    static final String NOT_LINKED =
            "Hephaestus cannot reply yet. Check that your Hephaestus account is active, linked to Slack, and a member of this workspace.";
    static final String FILE_ONLY =
            "Hephaestus does not read files. Write your question as a message. Hephaestus can answer questions about your workspace’s practices and help you think through your work.";
    static final String FILE_NOT_READ =
            "Hephaestus does not read files. The answer will be only to the text of your message.";
    static final String SLACK_MEMBERSHIP_REQUIRED =
            "Hephaestus can reply only if Slack confirms that you’re a full member of this Slack workspace.";
    static final String SLACK_MEMBERSHIP_UNAVAILABLE =
            "Hephaestus couldn’t verify your Slack workspace membership. Ask an admin to check the Slack connection.";

    private final SlackConversationWrites writes;
    private final SlackMessageService slack;
    private final SlackInteractiveReplyAdapter interactiveReplies;
    private final SlackNoticeActions notices;
    private final SlackConversationIdentityResolver identityResolver;
    private final SlackConversationInputGuard inputGuard;
    private final ConversationReadinessQuery conversationReadinessQuery;
    private final ConversationAdmission conversationAdmission;
    private final ConversationService conversations;
    private final ConversationEntryService entries;
    private final ConversationTurnService turns;
    private final ConversationTimeline timeline;

    public SlackConversationService(
            SlackConversationWrites writes,
            SlackMessageService slack,
            SlackInteractiveReplyAdapter interactiveReplies,
            SlackNoticeActions notices,
            SlackConversationIdentityResolver identityResolver,
            SlackConversationInputGuard inputGuard,
            ConversationReadinessQuery conversationReadinessQuery,
            ConversationAdmission conversationAdmission,
            ConversationService conversations,
            ConversationEntryService entries,
            ConversationTurnService turns,
            ConversationTimeline timeline) {
        this.writes = writes;
        this.slack = slack;
        this.interactiveReplies = interactiveReplies;
        this.notices = notices;
        this.identityResolver = identityResolver;
        this.inputGuard = inputGuard;
        this.conversationReadinessQuery = conversationReadinessQuery;
        this.conversationAdmission = conversationAdmission;
        this.conversations = conversations;
        this.entries = entries;
        this.turns = turns;
        this.timeline = timeline;
    }

    /**
     * @param threadTs the Slack thread's parent {@code ts}; equal to {@code ts} for a top-level message
     * @param withFile whether the message has a file, which Hephaestus does not read. Its text can then be blank
     */
    public record DirectMessage(String text, String ts, String threadTs, boolean withFile) {
        public DirectMessage(String text, String ts, String threadTs) {
            this(text, ts, threadTs, false);
        }
    }

    /**
     * @param ts the {@code ts} of the message, which an edit does not change
     * @param editedTs when the developer wrote this text
     */
    public record EditedMessage(String text, String ts, String editedTs) {}

    /** A message the developer wrote in the DM. */
    public void handleDm(
            String teamId, String channelId, String slackUserId, DirectMessage message, EventSteps attempt) {
        String text = message.text();
        String messageTs = message.ts();
        String threadTs = message.threadTs();
        if ((text.isBlank() && !message.withFile()) || slackUserId.isBlank() || attempt.completed(SUBMISSION_RECEIPT)) {
            return;
        }
        Optional<Source> connected = writes.source(teamId);
        if (connected.isEmpty()) {
            log.warn("Slack DM for unknown/inactive team {} — no workspace connection", teamId);
            return;
        }
        Source source = connected.get();
        long workspaceId = source.workspaceId();
        if (isForEarlierConnection(source, messageTs)) return;
        String replyTs = threadTs.equals(messageTs) ? null : threadTs;
        // A person who asks for human help gets this one reply also when the message waited for long.
        Optional<String> support = inputGuard.supportReply(text);
        if (support.isPresent()) {
            var notice = new SlackNotice(channelId, replyTs, messageTs, support.get(), false);
            replyOnce(source, teamId, slackUserId, messageTs, notice, attempt);
            return;
        }
        // The question is not stored either: a person who got no answer for this long asks again.
        if (attempt.isTooLateToRespond()) {
            log.info("Slack DM not answered: workspace={} reason=too_late", workspaceId);
            return;
        }
        SlackConversationInputGuard.Verdict verdict = inputGuard.decide(text);
        if (!verdict.allowsConversationTurn()) {
            if (verdict.responseText() != null && !verdict.responseText().isBlank()) {
                reply(
                        source,
                        teamId,
                        slackUserId,
                        channelId,
                        replyTs,
                        messageTs,
                        verdict.responseText(),
                        false,
                        null,
                        attempt);
            }
            log.info("Slack DM diverted by input guard: workspace={} action={}", workspaceId, verdict.action());
            return;
        }
        if (!checkMembership(source, teamId, channelId, slackUserId, attempt)) {
            return;
        }
        if (!conversationReadinessQuery.isReady(workspaceId)) {
            reply(
                    source,
                    teamId,
                    slackUserId,
                    channelId,
                    replyTs,
                    messageTs,
                    ConversationRefusal.UNAVAILABLE.userMessage(),
                    false,
                    null,
                    attempt);
            return;
        }
        Optional<Long> account = identityResolver.resolveActiveAccountId(workspaceId, teamId, slackUserId);
        if (account.isEmpty()) {
            reply(source, teamId, slackUserId, channelId, replyTs, messageTs, NOT_LINKED, true, null, attempt);
            return;
        }
        long accountId = account.get();
        Optional<ConversationRefusal> refusal = conversationAdmission.refusal(workspaceId, accountId);
        if (refusal.isPresent()) {
            reply(
                    source,
                    teamId,
                    slackUserId,
                    channelId,
                    replyTs,
                    messageTs,
                    refusal.get().userMessage(),
                    false,
                    accountId,
                    attempt);
            return;
        }
        if (text.isBlank()) {
            reply(source, teamId, slackUserId, channelId, replyTs, messageTs, FILE_ONLY, false, accountId, attempt);
            return;
        }
        if (mentor != null) {
            var recipient = mentor;
            var said = new MentorSlack.Message(teamId, channelId, messageTs);
            boolean taken = recipient.submit(workspaceId, accountId, said, replyTs, text, message.withFile());
            if (!taken) log.info("Slack DM not answered: workspace={} reason=refused_for_good", workspaceId);
            try {
                if (taken && message.withFile())
                    reply(
                            source,
                            teamId,
                            slackUserId,
                            channelId,
                            replyTs,
                            messageTs,
                            FILE_NOT_READ,
                            false,
                            accountId,
                            attempt);
                else writes.write(source, () -> attempt.claim(SUBMISSION_RECEIPT));
            } catch (ConnectionEndedException ended) {
                // The erasure of a disconnect tells the Mentors that it knows. This message can be the first of its
                // person, and its Mentor can start after that. A new token erases nothing.
                if (writes.storedWorkspace(teamId).isEmpty())
                    recipient.revise(workspaceId, said, slackUserId, null, null);
                throw ended;
            }
            return;
        }
        try {
            writes.write(source, () -> {
                if (!attempt.claim(SUBMISSION_RECEIPT)) return false;
                UUID conversationId = replyTs == null
                        ? topLevel(workspaceId, accountId, teamId, slackUserId, channelId)
                        : thread(workspaceId, accountId, teamId, slackUserId, channelId, replyTs);
                ConversationTurnService.Submission submission = turns.submit(
                        workspaceId,
                        conversationId,
                        new ConversationTurnService.Question(
                                ConversationTurn.Surface.SLACK,
                                text,
                                requestId(teamId, channelId, messageTs),
                                messageTs,
                                null,
                                message.withFile()));
                log.info(
                        "Accepted Slack Hephaestus question: workspace={} conversation={} turn={} new={}",
                        workspaceId,
                        submission.turn().getConversationId(),
                        submission.turn().getId(),
                        submission.created());
                return true;
            });
        } catch (ConversationRejectedException rejected) {
            reply(
                    source,
                    teamId,
                    slackUserId,
                    channelId,
                    replyTs,
                    messageTs,
                    rejected.reason().userMessage(),
                    false,
                    accountId,
                    attempt);
        }
    }

    private UUID topLevel(long workspaceId, long accountId, String teamId, String slackUserId, String channelId) {
        Conversation main = conversations.findOrCreateMain(workspaceId, accountId);
        conversations.bindSlackIdentity(workspaceId, main.getId(), teamId, slackUserId, channelId);
        return main.getId();
    }

    /**
     * The Hephaestus thread on the Slack thread's parent, which must be a message of this DM's conversation. Any other parent
     * is refused with {@code NOT_A_THREAD_PARENT}.
     */
    private UUID thread(
            long workspaceId, long accountId, String teamId, String slackUserId, String channelId, String parentTs) {
        ConversationEntry parent = conversations
                .findMainBySlack(workspaceId, accountId, teamId, slackUserId, channelId)
                .flatMap(main -> entries.findBySlackTs(workspaceId, main.getId(), parentTs))
                .orElseThrow(() ->
                        new ConversationRejectedException(ConversationRejectedException.Reason.NOT_A_THREAD_PARENT));
        return conversations.openThread(workspaceId, parent.getId()).getId();
    }

    /**
     * The developer edited a DM into words that ask for human help. Hephaestus answers no edit, but it still sends the
     * fixed support reply, however late, unless the message already got it.
     */
    public void replyAfterEdit(
            String teamId, String channelId, String slackUserId, EditedMessage edited, EventSteps attempt) {
        pointToHelp(teamId, channelId, slackUserId, edited, attempt);
        // The help comes first: it must not wait for a runtime that does not answer.
        var recipient = mentor;
        if (recipient != null && !slackUserId.isBlank() && !edited.editedTs().isBlank())
            writes.storedWorkspace(teamId)
                    .ifPresent(ws -> recipient.revise(
                            ws,
                            new MentorSlack.Message(teamId, channelId, edited.ts()),
                            slackUserId,
                            edited.editedTs(),
                            edited.text()));
    }

    private void pointToHelp(
            String teamId, String channelId, String slackUserId, EditedMessage edited, EventSteps attempt) {
        if (slackUserId.isBlank() || edited.ts().isBlank() || edited.text().isBlank()) return;
        writes.source(teamId)
                .ifPresent(source -> inputGuard
                        .supportReply(edited.text())
                        .filter(support -> !isForEarlierConnection(source, edited.editedTs()))
                        .ifPresent(support -> replyOnce(
                                source,
                                teamId,
                                slackUserId,
                                edited.ts(),
                                new SlackNotice(channelId, null, edited.editedTs(), support, false),
                                attempt)));
    }

    /** Sends the fixed support reply once. A stack trace of it reaches the log, so no name here says what it is. */
    private void replyOnce(
            Source source,
            String teamId,
            String slackUserId,
            String messageTs,
            SlackNotice notice,
            EventSteps attempt) {
        if (attempt.completed(SUBMISSION_RECEIPT)) return;
        requireAcceptedToken(source, teamId, slackUserId);
        writes.write(source, () -> {
            if (!attempt.claim(SUBMISSION_RECEIPT)) return false;
            notices.reply(source.workspaceId(), teamId, slackUserId, notice, messageTs);
            return true;
        });
    }

    /**
     * The outbox does not repeat a reply that Slack refused. So a token that Slack refuses must show here, where the event
     * can wait for a new one. Nothing else that Slack says about the person holds the reply back.
     */
    private void requireAcceptedToken(Source source, String teamId, String slackUserId) {
        try {
            slack.isCurrentFullMember(source.workspaceId(), teamId, slackUserId);
        } catch (SlackMembershipUnavailableException unavailable) {
            if (unavailable.isWithoutToken() || writes.refusesToken(source.workspaceId())) throw unavailable;
        }
    }

    private boolean isForEarlierConnection(Source source, String ts) {
        if (!writes.predatesConnection(source.workspaceId(), ts)) return false;
        EarlierConnection.logNotAnswered(source.workspaceId());
        return true;
    }

    /**
     * The developer edited a DM: the ledger keeps the new text and marks it edited. A message with a file can lose all its
     * words, and then nothing of it is left to keep, as after a deletion.
     */
    public void handleEdit(
            String teamId, String channelId, String slackUserId, String messageTs, String text, EventSteps attempt) {
        if (slackUserId.isBlank()) return;
        originalMessage(teamId, channelId, messageTs).ifPresent(found -> {
            ConversationEntry entry = found.entry();
            if (!entry.isRedacted()
                    && identityResolver
                            .resolveActiveAccountId(found.workspaceId(), teamId, slackUserId)
                            .filter(entry.getAccountId()::equals)
                            .isPresent()
                    && conversations
                            .findMainBySlack(found.workspaceId(), entry.getAccountId(), teamId, slackUserId, channelId)
                            .isPresent()) {
                writes.changeStored(found.workspaceId(), teamId, () -> {
                    if (!attempt.claim("slack.conversation.edit")) return;
                    if (text.isBlank()) entries.deleteMessage(found.workspaceId(), entry.getId());
                    else entries.editSlackMessage(found.workspaceId(), entry.getConversationId(), messageTs, text);
                });
            }
        });
    }

    /** The developer deleted a DM: the ledger erases it and stops Hephaestus's work on it. */
    public void handleDelete(
            String teamId, String channelId, String slackUserId, String deletedTs, EventSteps attempt) {
        if (channelId.isBlank() || deletedTs.isBlank()) return;
        var stored = writes.storedWorkspace(teamId);
        stored.ifPresent(workspaceId -> writes.endWaiting(workspaceId, channelId, deletedTs, attempt));
        // The signed deletion identifies the original message even when Slack omits the author or the DM was rebound.
        originalMessage(teamId, channelId, deletedTs)
                .filter(found -> slackUserId.isBlank()
                        || !conversations.hasConflictingSlackSender(
                                found.workspaceId(), teamId, channelId, slackUserId))
                .ifPresent(found -> writes.changeStored(found.workspaceId(), teamId, () -> {
                    if (attempt.claim("slack.conversation.delete")) {
                        entries.deleteMessage(found.workspaceId(), found.entry().getId());
                    }
                }));
        var recipient = mentor;
        if (recipient != null)
            stored.ifPresent(workspaceId -> recipient.revise(
                    workspaceId, new MentorSlack.Message(teamId, channelId, deletedTs), slackUserId, null, null));
    }

    /** The developer pressed Helpful or Not helpful under one of Hephaestus's answers. */
    public void handleFeedback(String teamId, String channelId, String slackUserId, String value) {
        Optional<SlackConversationPosts.Feedback> feedback = SlackConversationPosts.feedback(value);
        Optional<Source> source = writes.source(teamId);
        if (feedback.isEmpty() || source.isEmpty()) {
            return;
        }
        long workspaceId = source.get().workspaceId();
        Optional<Conversation> main = identityResolver
                .resolveActiveAccountId(workspaceId, teamId, slackUserId)
                .flatMap(accountId ->
                        conversations.findMainBySlack(workspaceId, accountId, teamId, slackUserId, channelId));
        if (main.isEmpty()) {
            return;
        }
        UUID entryId = feedback.get().entryId();
        try {
            timeline.requireOwnedEntry(workspaceId, main.get().getAccountId(), entryId);
            entries.vote(workspaceId, entryId, feedback.get().vote());
        } catch (EntityNotFoundException | ConversationRejectedException refused) {
            log.debug(
                    "Slack feedback on entry {} not recorded: {}",
                    entryId,
                    refused instanceof ConversationRejectedException rejected
                            ? rejected.reason()
                            : refused.getClass().getSimpleName());
        }
    }

    private record OwnMessage(long workspaceId, ConversationEntry entry) {}

    /** The submission key stays fixed even if the account later uses another DM. */
    private Optional<OwnMessage> originalMessage(String teamId, String channelId, String ts) {
        Optional<Long> workspaceOpt = writes.storedWorkspace(teamId);
        if (workspaceOpt.isEmpty() || channelId.isBlank() || ts.isBlank()) {
            return Optional.empty();
        }
        long workspaceId = workspaceOpt.get();
        return entries.findSlackMessage(workspaceId, requestId(teamId, channelId, ts))
                .filter(entry -> ts.equals(entry.getSlackTs()))
                .map(entry -> new OwnMessage(workspaceId, entry));
    }

    /** The idempotency key of a Slack message: the same message always submits the same question. */
    static String requestId(String teamId, String channelId, String messageTs) {
        return "slack:" + teamId + ":" + channelId + ":" + messageTs;
    }

    private boolean checkMembership(
            Source source, String teamId, String channelId, String slackUserId, EventSteps attempt) {
        try {
            if (slack.isCurrentFullMember(source.workspaceId(), teamId, slackUserId)) return true;
        } catch (SlackMembershipUnavailableException unavailable) {
            if (attempt.isLastCounted() && !TransientFailures.isTransient(unavailable)) {
                // Keep submission open so an operator can replay the question after the connection is fixed.
                refuseMembership(source, channelId, slackUserId, SLACK_MEMBERSHIP_UNAVAILABLE, false, attempt);
            }
            throw unavailable;
        }
        refuseMembership(source, channelId, slackUserId, SLACK_MEMBERSHIP_REQUIRED, true, attempt);
        return false;
    }

    private void refuseMembership(
            Source source,
            String channelId,
            String slackUserId,
            String text,
            boolean closesSubmission,
            EventSteps attempt) {
        long workspaceId = source.workspaceId();
        // Slack's ephemeral replies have no readback. Commit the receipt before sending, so a replay never repeats it.
        boolean claimed = writes.write(
                source,
                () -> (!closesSubmission || attempt.claim(SUBMISSION_RECEIPT))
                        && attempt.claim(MEMBERSHIP_REPLY_RECEIPT));
        if (!claimed) return;
        try {
            interactiveReplies.sendEphemeralForWorkspace(workspaceId, channelId, slackUserId, List.of(), text);
        } catch (SlackSendException failed) {
            log.warn("Slack DM membership refusal could not be posted: workspace={}", workspaceId);
        }
    }

    private void reply(
            Source source,
            String teamId,
            String slackUserId,
            String channelId,
            @Nullable String threadTs,
            String messageTs,
            String text,
            boolean linkAccount,
            @Nullable Long accountId,
            EventSteps attempt) {
        writes.write(source, () -> {
            if (!attempt.claim(SUBMISSION_RECEIPT)) return false;
            notices.reply(
                    source.workspaceId(),
                    teamId,
                    slackUserId,
                    accountId,
                    new SlackNotice(channelId, threadTs, messageTs, text, linkAccount));
            return true;
        });
    }
}
