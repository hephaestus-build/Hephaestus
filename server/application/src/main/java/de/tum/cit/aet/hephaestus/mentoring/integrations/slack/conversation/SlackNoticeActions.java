package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.actions.action.ActionNames;
import de.tum.cit.aet.hephaestus.actions.action.ActionRequest;
import de.tum.cit.aet.hephaestus.actions.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.LaneAction;
import de.tum.cit.aet.hephaestus.actions.action.RestoreScope;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Durable DM notices that have no conversation entry, such as an admission refusal or an account-link request. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackNoticeActions {
    /** Only the key of an answer of Hephaestus has this part. */
    static final String PERSONAL = ":personal:";

    /** The start of an answer's name in its session. */
    private static final String ANSWER = "reply:";

    private static final String LOCK = "slack-answer:";

    private final AgentActions actions;
    private final ActionRevisions revisions;
    private final ObjectMapper mapper;
    private final GitProviderRegistry providers;
    private final ActionNames names;
    private final SlackReplyRemovals replies;
    private final ApplicationEventPublisher events;

    @Transactional
    public void reply(long workspaceId, String teamId, String userId, @Nullable Long accountId, SlackNotice notice) {
        String source = teamId + ":" + notice.channelId() + ":" + notice.messageTs();
        actions.enqueue(request(workspaceId, teamId, userId, accountId, notice, source));
    }

    /** Where an answer of Hephaestus goes. {@code name} is its {@link #answerName}. */
    record Answer(String team, String user, long account, String name) {}

    /** @return false when the session removed the answer before it arrived here */
    @Transactional
    public boolean answer(long workspaceId, Answer to, SlackNotice notice) {
        var personal = Objects.requireNonNull(notice.personal());
        names.lock(workspaceId, LOCK + to.name());
        if (replies.refusesMentorAnswer(workspaceId, to.name())) return false;
        String source = to.team() + ":" + notice.channelId() + ":" + notice.messageTs() + PERSONAL + to.account() + ":"
                + personal.key() + ":" + to.name();
        actions.enqueue(request(workspaceId, to.team(), to.user(), to.account(), notice, source));
        return true;
    }

    /**
     * An answer as the outbox names it: the person whose Mentor wrote it, and its number there. So it keeps its name when
     * the personal session of another account takes it over.
     *
     * @param message the name in the session of {@code account}, as {@code SessionReplies.Reply} gives it
     * @return null for a message that is not an answer
     */
    static @Nullable String answerName(long account, String message) {
        if (!message.startsWith(ANSWER)) return null;
        String rest = message.substring(ANSWER.length());
        return rest.contains(":") ? rest.replace(':', '/') : account + "/" + rest;
    }

    /** The name of an answer in the session that sent it. {@code key} is the key of its action. */
    static String sessionName(String key) {
        return ANSWER + key.substring(key.lastIndexOf('/') + 1);
    }

    /**
     * The session removed an answer: one that waits is not sent, and one that Slack can have is taken out of the direct
     * message. The call that brings the answer can still be on its way, so an unknown one is refused later.
     */
    @Transactional
    public void takeBackAnswer(long workspaceId, long account, String name, Instant deletedAt) {
        names.lock(workspaceId, LOCK + name);
        var answer = names.newest(workspaceId, account, SlackMessageAdapter.NOTICE, ":" + name)
                .orElse(null);
        if (answer != null) takeBack(workspaceId, account, answer, answer.idempotencyKey(), deletedAt);
        else replies.refuseMentorAnswer(workspaceId, account, name);
    }

    /** The key keeps its original owner across a verified claim. The subject follows the claim. */
    public @Nullable Long mentorSubject(long workspaceId, UUID action) {
        return actions.subjectAccount(workspaceId, action).orElse(null);
    }

    /** Whether the answer to this message, if there is one, still belongs to the account. */
    @Transactional
    public boolean mentorAnswers(long workspaceId, String team, String channel, String ts, long account) {
        return actions.newestWithKeyPrefix(workspaceId, mentorPrefix(workspaceId, team, channel, ts))
                .map(answer -> Objects.equals(mentorSubject(workspaceId, answer.id()), account))
                .orElse(true);
    }

    /**
     * The person deleted a message to Hephaestus: an answer that waits is not sent, and one that Slack can have is
     * taken out of the direct message.
     *
     * @param linked the account that is linked to the sender now, or null when Slack named no sender or none is linked
     * @return the account whose Mentor holds the message, or null when none is known
     */
    @Transactional
    public @Nullable Long takeBackMentor(
            long workspaceId, String team, String channel, String ts, @Nullable Long linked, Instant deletedAt) {
        String prefix = mentorPrefix(workspaceId, team, channel, ts);
        var answer = actions.newestWithKeyPrefix(workspaceId, prefix).orElse(null);
        // A direct message has one person, so an earlier notice in it names the account when the deletion does not.
        if (answer == null)
            return linked != null
                    ? linked
                    : actions.newestSubjectInLane(workspaceId, lane(workspaceId, channel))
                            .orElse(null);
        var subject = mentorSubject(workspaceId, answer.id());
        if (subject == null) return null;
        takeBack(workspaceId, subject, answer, prefix, deletedAt);
        return subject;
    }

    private void takeBack(long workspaceId, long subject, LaneAction found, String prefix, Instant deletedAt) {
        var answer = found;
        actions.withdrawWithKeyPrefix(workspaceId, prefix);
        if (live(answer.state())) {
            answer = actions.newestWithKeyPrefix(workspaceId, prefix).orElse(answer);
            tellWithdrawn(workspaceId, answer);
        }
        if (canBeInSlack(answer)) {
            var notice = actions.payload(workspaceId, answer.id())
                    .map(sent -> mapper.readValue(sent, SlackNotice.class))
                    .orElse(null);
            var key = answer.idempotencyKey().split(":", -1);
            replies.removeMentorAnswer(
                    workspaceId,
                    subject,
                    answer.id(),
                    new SlackReplyRemovals.Removal(
                            key[2],
                            key[3],
                            notice == null ? null : notice.threadTs(),
                            key[4],
                            postedAt(answer),
                            deletedAt));
        }
    }

    /** One that still runs can be sending. Its removal waits for the end. */
    private static boolean canBeInSlack(LaneAction answer) {
        return live(answer.state()) || answer.state() == ActionState.UNCERTAIN || answer.receipt() != null;
    }

    private @Nullable String postedAt(LaneAction answer) {
        return answer.receipt() == null
                ? null
                : SlackMessageContent.Receipt.from(mapper, answer.receipt()).ts();
    }

    /**
     * Hephaestus's answer to a deleted message, as its removal needs it.
     *
     * @param ts when Slack posted it, or null when Slack did not confirm it
     * @param deliveryKey what its metadata in Slack carries
     */
    public record DeletedAnswer(ActionState state, @Nullable String ts, String deliveryKey) {
        boolean running() {
            return live(state);
        }
    }

    /** Empty when the removal is not for an answer of a personal session, or the outbox no longer has the answer. */
    @Transactional
    public Optional<DeletedAnswer> deletedAnswer(long workspaceId, UUID id, SlackReplyRemovals.Removal removal) {
        return actions.newestWithKeyPrefix(
                        workspaceId, mentorPrefix(workspaceId, removal.team(), removal.channel(), removal.after()))
                .filter(answer -> answer.id().equals(id))
                .flatMap(answer -> actions.deliveryKey(workspaceId, id)
                        .map(key -> new DeletedAnswer(answer.state(), postedAt(answer), key)));
    }

    /**
     * The outbox tells an owner only about an end that an attempt reached, and a withdrawal ends a waiting answer without
     * one. An answer that an attempt still holds ends there.
     */
    private void tellWithdrawn(long workspaceId, LaneAction answer) {
        if (live(answer.state())) return;
        String mentorKey = answer.idempotencyKey().split(":", -1)[7];
        events.publishEvent(new SlackConversation.Settlement(
                workspaceId, answer.id(), mentorKey, answer.state() == ActionState.UNCERTAIN ? "uncertain" : "failed"));
    }

    private static boolean live(ActionState state) {
        return state == ActionState.ADMITTED || state == ActionState.EXECUTING;
    }

    private static String mentorPrefix(long workspaceId, String team, String channel, String ts) {
        return "slack_notice:" + workspaceId + ":" + team + ":" + channel + ":" + ts + PERSONAL;
    }

    static String lane(long workspaceId, String channel) {
        return "slack_dm:" + workspaceId + ":" + channel;
    }

    /**
     * The fixed reply that points to human help. Another notice to the same message does not hold it back. An edit does
     * not repeat it while the outbox keeps the earlier one, unless that one failed or was cancelled. The repeated reply
     * looks for the earlier one in Slack first.
     *
     * @param messageTs the message itself, also when {@code notice} answers an edit of it
     */
    @Transactional
    public void reply(long workspaceId, String teamId, String userId, SlackNotice notice, String messageTs) {
        String source = teamId + ":" + notice.channelId() + ":" + messageTs + ":support";
        revisions.enqueueAgain(
                request(workspaceId, teamId, userId, null, notice.answering(messageTs), source),
                Duration.ZERO,
                Set.of(ActionState.FAILED, ActionState.CANCELLED));
    }

    /** @param source what the notice answers. A second notice with the same source is not sent. */
    private ActionRequest request(
            long workspaceId,
            String teamId,
            String userId,
            @Nullable Long accountId,
            SlackNotice notice,
            String source) {
        var recipient = new PersonIdentity(
                providers.resolveProviderId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL),
                userId,
                teamId);
        return new ActionRequest(
                SlackMessageAdapter.NOTICE,
                workspaceId,
                lane(workspaceId, notice.channelId()),
                "slack_notice:" + workspaceId + ":" + source,
                DeliveryKeys.key(DeliveryKeys.Kind.NOTIFY, workspaceId, "slack:" + source, notice.channelId()),
                mapper.valueToTree(notice),
                accountId,
                3,
                Instant.now().plus(Duration.ofDays(1)),
                recipient,
                new RestoreScope.SourceTime(
                        Objects.requireNonNullElse(SlackTs.toInstant(notice.messageTs()), Instant.EPOCH)));
    }
}
