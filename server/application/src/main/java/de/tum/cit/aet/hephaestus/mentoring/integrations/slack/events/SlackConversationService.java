package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackNotice;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackNoticeActions;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.EarlierConnection;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackConversationWrites.Source;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMembershipUnavailableException;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentoring.settings.Conversations;
import de.tum.cit.aet.hephaestus.mentoring.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Checks whether a direct message can enter a private conversation. Refusals and support replies use fixed notices.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackConversationService {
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
    private final MentoringPermission permission;

    public SlackConversationService(
            SlackConversationWrites writes,
            SlackMessageService slack,
            SlackInteractiveReplyAdapter interactiveReplies,
            SlackNoticeActions notices,
            SlackConversationIdentityResolver identityResolver,
            SlackConversationInputGuard inputGuard,
            ConversationReadinessQuery conversationReadinessQuery,
            ConversationAdmission conversationAdmission,
            MentoringPermission permission) {
        this.writes = writes;
        this.slack = slack;
        this.interactiveReplies = interactiveReplies;
        this.notices = notices;
        this.identityResolver = identityResolver;
        this.inputGuard = inputGuard;
        this.conversationReadinessQuery = conversationReadinessQuery;
        this.conversationAdmission = conversationAdmission;
        this.permission = permission;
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
    public boolean handleDm(
            Receiver receiver,
            String teamId,
            String channelId,
            String slackUserId,
            DirectMessage message,
            EventSteps attempt) {
        String text = message.text();
        String messageTs = message.ts();
        String threadTs = message.threadTs();
        if ((text.isBlank() && !message.withFile()) || slackUserId.isBlank() || attempt.completed(SUBMISSION_RECEIPT)) {
            return false;
        }
        Optional<Source> connected = writes.source(receiver, teamId);
        if (connected.isEmpty()) {
            log.warn("Slack DM for unknown/inactive team {} — no workspace connection", teamId);
            return false;
        }
        Source source = connected.get();
        long workspaceId = source.workspaceId();
        if (isForEarlierConnection(source, messageTs)) {
            attempt.unanswered(Unanswered.BEFORE_CONNECTION);
            return false;
        }
        String replyTs = threadTs.equals(messageTs) ? null : threadTs;
        // A person who asks for human help gets this one reply without an account, while private conversations are off,
        // and also when the message waited for long.
        Optional<String> support = inputGuard.supportReply(text);
        if (support.isPresent()) {
            var notice = new SlackNotice(channelId, replyTs, messageTs, support.get(), false);
            replyOnce(source, teamId, slackUserId, messageTs, notice, attempt);
            return false;
        }
        // No other fixed reply either, such as the one that says how to link an account: each is a private message.
        var off = permission.off(workspaceId, source.connection().connectionId(), Conversations.PRIVATE);
        if (off.isPresent()) {
            attempt.unanswered(off.get().unanswered());
            return false;
        }
        Optional<Long> account = identityResolver.resolveActiveAccountId(workspaceId, teamId, slackUserId);
        if (account.isEmpty()) {
            var notice = new SlackNotice(channelId, replyTs, messageTs, NOT_LINKED, true);
            writes.write(source, () -> {
                if (!attempt.claim(SUBMISSION_RECEIPT)) return false;
                if (!notices.howToLink(workspaceId, teamId, slackUserId, notice))
                    attempt.unanswered(Unanswered.NOT_LINKED);
                return true;
            });
            return false;
        }
        // The question is not stored either: a person who got no answer for this long asks again.
        if (attempt.isTooLateToRespond()) {
            attempt.unanswered(Unanswered.TOO_LATE);
            return false;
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
            } else attempt.unanswered(Unanswered.INSULT);
            log.info("Slack DM diverted by input guard: workspace={} action={}", workspaceId, verdict.action());
            return false;
        }
        if (!checkMembership(source, teamId, channelId, slackUserId, attempt)) {
            return false;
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
            return false;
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
            return false;
        }
        if (text.isBlank()) {
            reply(source, teamId, slackUserId, channelId, replyTs, messageTs, FILE_ONLY, false, accountId, attempt);
            return false;
        }
        return writes.write(source, () -> {
            if (message.withFile() && attempt.claim("slack.conversation.file")) {
                notices.reply(
                        workspaceId,
                        teamId,
                        slackUserId,
                        accountId,
                        new SlackNotice(channelId, replyTs, messageTs, FILE_NOT_READ, false));
            }
            return true;
        });
    }

    public enum Edit {
        IGNORE,
        FORGET,
        REVISE
    }

    /** A support reply is a fixed notice. Its question must not enter the personal session. */
    public Edit replyAfterEdit(
            Receiver receiver,
            String teamId,
            String channelId,
            String slackUserId,
            EditedMessage edited,
            EventSteps attempt) {
        if (slackUserId.isBlank() || edited.ts().isBlank() || channelId.isBlank()) return Edit.IGNORE;
        var source = writes.source(receiver, teamId).orElse(null);
        if (source == null) return writes.storedWorkspace(receiver, teamId).isPresent() ? Edit.FORGET : Edit.IGNORE;
        if (edited.text().isBlank() || isForEarlierConnection(source, edited.editedTs())) return Edit.FORGET;
        var support = inputGuard.supportReply(edited.text());
        if (support.isPresent()) {
            replyOnce(
                    source,
                    teamId,
                    slackUserId,
                    edited.ts(),
                    new SlackNotice(channelId, null, edited.editedTs(), support.get(), false),
                    attempt);
            return Edit.FORGET;
        }
        if (attempt.isTooLateToRespond()
                || !inputGuard.decide(edited.text()).allowsConversationTurn()
                || isForEarlierConnection(source, edited.ts())) return Edit.FORGET;
        return Edit.REVISE;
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
            if (unavailable.isWithoutToken() || writes.refusesToken(source)) throw unavailable;
        }
    }

    private boolean isForEarlierConnection(Source source, String ts) {
        if (source.since() == null || !EarlierConnection.owns(ts, source.since())) return false;
        EarlierConnection.logNotAnswered(source.workspaceId());
        return true;
    }

    /** The person deleted a message: what waits of it ends, and Hephaestus forgets it. */
    public boolean handleDelete(
            Receiver receiver,
            String teamId,
            String channelId,
            String slackUserId,
            String deletedTs,
            EventSteps attempt) {
        if (channelId.isBlank() || deletedTs.isBlank()) return false;
        var workspace = writes.storedWorkspace(receiver, teamId);
        if (workspace.isEmpty()) return false;
        writes.endWaiting(workspace.get(), channelId, deletedTs, attempt);
        return true;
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
