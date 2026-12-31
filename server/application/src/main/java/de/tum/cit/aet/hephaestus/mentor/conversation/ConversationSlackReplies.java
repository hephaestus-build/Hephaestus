package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.actions.action.ActionRequest;
import de.tum.cit.aet.hephaestus.actions.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys.Kind;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.actions.action.LaneAction;
import de.tum.cit.aet.hephaestus.actions.action.RestoreScope;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.actions.action.Wanted;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** One completed Slack reply, keyed by its ledger entry and owned by the outbox. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ConversationSlackReplies {

    /** Covers sends and the history reads that resolve unknown outcomes. */
    static final int MAX_ATTEMPTS = 3;

    /** A deleted question takes its reply out of Slack when Slack posted the reply less than this long ago. */
    static final Duration DELETED_WITH_QUESTION = Duration.ofHours(24);

    private static final Set<ActionState> ENDED =
            Set.of(ActionState.DONE, ActionState.UNCERTAIN, ActionState.FAILED, ActionState.CANCELLED);

    /** About a day of attempts under the outbox's backoff. */
    private static final int MAX_DELETE_ATTEMPTS = 30;

    /** Enough attempts at the longest backoff to last until the removal for a person's erasure expires. */
    private static final int MAX_ERASURE_ATTEMPTS = 1_000;

    private static final String REPLY = "slack_reply:";
    private static final String DIGEST = "slack_digest:";

    /**
     * What an action posts, or takes back.
     *
     * @param turnId the turn whose reply it is; {@code null} on a removal and on a note of the retired weekly digest
     * @param reply where the reply goes; {@code null} on a removal and on a note of the retired weekly digest
     * @param removal the reply that goes with its question; {@code null} on a post and for a person's erasure
     * @param erased the locator of the reply that goes for a person's erasure; {@code null} on every other action
     */
    public record Payload(
            UUID entryId,
            @Nullable UUID turnId,
            @Nullable ReplyRoute reply,
            @Nullable Removal removal,
            @Nullable String erased) {
        /** Whether the action takes a reply back. */
        public boolean takesBack() {
            return removal != null || erased != null;
        }
    }

    public record ReplyRoute(
            String team, String channel, @Nullable String threadTs, String sourceTs, SlackKind kind) {}

    /**
     * The reply to a question that its author deleted.
     *
     * @param threadTs the Slack thread that holds it; {@code null} at the top level of the DM
     * @param after the Slack timestamp that the reply follows
     * @param ts the Slack timestamp of the reply; {@code null} when only the DM can tell whether it holds one
     * @param questionDeletedAt when the question was erased
     */
    public record Removal(
            String team,
            String channel,
            @Nullable String threadTs,
            String after,
            @Nullable String ts,
            Instant questionDeletedAt) {

        /** By the time of the delete: the removal can run much later. */
        public boolean reaches(String posted) {
            Instant at = SlackMessageTime.toInstant(posted);
            return at != null && at.plus(DELETED_WITH_QUESTION).isAfter(questionDeletedAt);
        }
    }

    private final ConversationEntryRepository entries;
    private final ConversationSlackMessages messages;
    private final AgentActions actions;
    private final ActionRevisions revisions;
    private final ObjectMapper mapper;
    private final OwnerScope owners;

    public static String replyKey(UUID questionId) {
        return REPLY + questionId;
    }

    public static String digestKey(UUID digestId) {
        return DIGEST + digestId;
    }

    /** What an attempt of a post carries out. */
    public Payload payload(JsonNode payload) {
        return mapper.treeToValue(payload, Payload.class);
    }

    /** How a post stands, as its action shows it; {@code null} without an action, and once it is taken back. */
    public static ConversationEntry.@Nullable SlackDelivery delivery(@Nullable LaneAction post) {
        if (post == null || post.wanted() == Wanted.GONE) return null;
        return switch (post.state()) {
            case ADMITTED -> ConversationEntry.SlackDelivery.PENDING;
            case EXECUTING ->
                post.rereading() ? ConversationEntry.SlackDelivery.UNCERTAIN : ConversationEntry.SlackDelivery.PENDING;
            case DONE -> ConversationEntry.SlackDelivery.DELIVERED;
            case UNCERTAIN -> ConversationEntry.SlackDelivery.UNCERTAIN;
            case FAILED, CANCELLED -> ConversationEntry.SlackDelivery.FAILED;
        };
    }

    /** How the post under {@code key} stands. */
    @Transactional(readOnly = true)
    public ConversationEntry.@Nullable SlackDelivery delivery(long workspaceId, String key) {
        return delivery(actions.byKeys(workspaceId, List.of(key)).get(key));
    }

    /** The action of a Slack turn's question, including an action another replica already claimed. */
    @Transactional(readOnly = true)
    public Optional<UUID> forQuestion(long workspaceId, UUID questionId) {
        return Optional.ofNullable(actions.byKeys(workspaceId, List.of(replyKey(questionId)))
                        .get(replyKey(questionId)))
                .map(LaneAction::id);
    }

    /** The entry that a post's key names. */
    public static UUID entryOf(String idempotencyKey) {
        return UUID.fromString(idempotencyKey.substring(idempotencyKey.indexOf(':') + 1));
    }

    /** A Slack turn ended: enqueue its complete reply in the same transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ended(ConversationTurn turn, long accountId, ConversationEntry question) {
        UUID questionId = question.getId();
        long workspaceId = turn.getWorkspaceId();
        var access = messages.slackTurn(workspaceId, turn.getId()).orElse(null);
        if (access == null) return;
        String team = access.teamId();
        String ts = access.questionSlackTs();
        String channel = access.channelId();
        String source = turn.getRequestId();
        if (team == null || ts == null || !source.equals("slack:" + team + ":" + channel + ":" + ts)) return;
        boolean answer = turn.getStatus() == ConversationTurn.Status.DONE
                && access.messages().stream()
                        .anyMatch(row -> !row.text().isBlank() || !row.links().isEmpty());
        String deliveryKey = answer
                ? DeliveryKeys.key(Kind.SLACK, workspaceId, team, channel, source)
                : DeliveryKeys.key(Kind.SLACK, workspaceId, team, channel, "FAILURE", source);
        var route = new ReplyRoute(team, channel, access.threadTs(), ts, answer ? SlackKind.ANSWER : SlackKind.FAILURE);
        Instant sourceTime =
                Objects.requireNonNullElse(SlackMessageTime.toInstant(question.getSlackTs()), Instant.EPOCH);
        actions.enqueue(request(
                workspaceId,
                accountId,
                replyKey(questionId),
                deliveryKey,
                new Payload(questionId, turn.getId(), route, null, null),
                sourceTime));
    }

    /**
     * The durable ledger event runs after redaction commits, without its conversation locks, as the account whose
     * entries changed.
     */
    @ApplicationModuleListener(propagation = Propagation.REQUIRES_NEW)
    public void changed(ConversationLedgerEvents.EntryChanged changed) {
        owners.ofJob(changed.accountId());
        forget(changed.workspaceId(), changed.entryIds());
    }

    /** Also called by action settlement if its source was erased while the action was still live. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetRedacted(long workspaceId, Collection<UUID> ids) {
        forget(workspaceId, ids);
    }

    /**
     * A reply is keyed by its question, so a redacted answer forgets the reply of its question once no answer of the
     * turn is left. An older redacted answer beside a live one keeps the reply. An erased question also takes the reply
     * out of Slack. The lock waits for a send that is ending, so either this finds how the send ended, or the send ends
     * later and finds the question erased. A question that stays can still be deleted later, so the timestamp of its
     * forgotten reply moves to its answer. A reply that Slack never confirmed has no timestamp, and only its row holds
     * the delivery key that finds it, so that row stays with the question.
     */
    private void forget(long workspaceId, Collection<UUID> ids) {
        if (ids.isEmpty()) return;
        messages.holdConversations(workspaceId, ids);
        var kept = entries.findUnredactedIds(workspaceId, ids);
        var takenBack = entries.findQuestionsWithEveryAnswerRedacted(workspaceId, ids.toArray(UUID[]::new));
        var keys = Stream.concat(
                        ids.stream()
                                .filter(id -> !kept.contains(id))
                                .flatMap(id -> Stream.of(replyKey(id), digestKey(id))),
                        takenBack.stream().map(ConversationSlackReplies::replyKey))
                .distinct()
                .toList();
        if (keys.isEmpty()) return;
        revisions.lockByKeys(workspaceId, keys);
        var posts = actions.byKeys(workspaceId, keys);
        posts.forEach((key, post) -> {
            String ts = timestamp(post);
            if (!key.startsWith(REPLY) || ts == null) return;
            messages.turnForQuestion(workspaceId, entryOf(key))
                    .ifPresent(turn -> messages.linkTakenBack(workspaceId, turn.getId(), ts));
        });
        // An event can name the answer without its question: one event holds at most 100 entries of a deletion.
        var questions =
                Stream.concat(ids.stream(), takenBack.stream()).distinct().toList();
        for (var question : entries.findDeletedSlackQuestions(workspaceId, questions))
            takeBack(workspaceId, question, posts.get(replyKey(question.id())));
        var standing = Set.copyOf(entries.findUnredactedIds(workspaceId, takenBack));
        actions.forgetEnded(
                workspaceId,
                keys.stream()
                        .filter(key -> {
                            var post = posts.get(key);
                            return post == null || !post.unproven() || !standing.contains(entryOf(key));
                        })
                        .toList());
    }

    /** Where Slack confirmed the post. */
    private @Nullable String timestamp(LaneAction post) {
        if (post.wanted() == Wanted.GONE || post.receipt() == null) return null;
        String ts = mapper.readTree(post.receipt()).path("ts").asString("");
        return ts.isEmpty() ? null : ts;
    }

    /** Takes the reply out of Slack on the row of its post, so that each message has one row. */
    private void takeBack(
            long workspaceId, ConversationEntryRepository.DeletedQuestion question, @Nullable LaneAction post) {
        // A live post ends first, and its end comes here again. A removal is asked for once.
        if (post != null && (post.wanted() == Wanted.GONE || !ENDED.contains(post.state()))) return;
        String ts = question.answerTs();
        // The note of a failed turn can have no answer that keeps its timestamp.
        if (ts == null && post != null) ts = timestamp(post);
        String key = replyKey(question.id());
        // A reply without a known timestamp is found by the delivery key of its post.
        String deliveryKey = deliveryKey(workspaceId, key, post);
        if (ts == null && !(post != null && post.unproven() && canBeFound(question, post, deliveryKey))) return;
        String after = question.questionTs() != null ? question.questionTs() : ts;
        if (after == null) return;
        var removal = new Removal(
                question.teamId(), question.channelId(), question.threadTs(), after, ts, question.deletedAt());
        if (ts != null && !removal.reaches(ts)) return;
        remove(
                workspaceId,
                key,
                deliveryKey,
                new Payload(question.id(), null, null, removal, null),
                question.accountId(),
                MAX_DELETE_ATTEMPTS,
                null);
    }

    /**
     * Takes a reply out of Slack for a person's erasure, until {@code expiresAt}. The action names no account, so it
     * stays when the account goes.
     *
     * @param post the ended action of the reply, if the outbox still has it
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseReply(
            long workspaceId, UUID questionId, String locator, @Nullable LaneAction post, Instant expiresAt) {
        String key = replyKey(questionId);
        remove(
                workspaceId,
                key,
                deliveryKey(workspaceId, key, post),
                new Payload(questionId, null, null, null, locator),
                null,
                MAX_ERASURE_ATTEMPTS,
                expiresAt);
    }

    /**
     * Takes a Mentor's answer out of Slack after the person deleted the question. No conversation entry holds this
     * answer, so the id of its action names it, as in the locator that a person's erasure uses.
     *
     * @param removal names the answer by its Slack timestamp, or has none when Slack did not confirm the answer
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void removeMentorAnswer(long workspaceId, long accountId, UUID answer, Removal removal) {
        if (removal.ts() != null && !removal.reaches(removal.ts())) return;
        String key = replyKey(answer);
        // A removal is asked for once.
        if (actions.byKeys(workspaceId, List.of(key)).containsKey(key)) return;
        remove(
                workspaceId,
                key,
                key,
                new Payload(answer, null, null, removal, null),
                accountId,
                MAX_DELETE_ATTEMPTS,
                null);
    }

    /** The key that the message carries. Without the action of its post, nobody knows it. */
    private String deliveryKey(long workspaceId, String key, @Nullable LaneAction post) {
        return Optional.ofNullable(post)
                .flatMap(row -> actions.deliveryKey(workspaceId, row.id()))
                .orElse(key);
    }

    private void remove(
            long workspaceId,
            String key,
            String deliveryKey,
            Payload payload,
            @Nullable Long accountId,
            int maxAttempts,
            @Nullable Instant expiresAt) {
        revisions.enqueueAgain(
                new ActionRequest(
                        SlackMessageAdapter.POST,
                        workspaceId,
                        key,
                        key,
                        deliveryKey,
                        mapper.valueToTree(payload),
                        accountId,
                        maxAttempts,
                        expiresAt,
                        null,
                        RestoreScope.NotNeeded.INSTANCE,
                        Wanted.GONE,
                        null),
                Duration.ZERO,
                ENDED);
    }

    /** Whether a read of the DM can tell if it holds the reply, and the reply can be young enough to go. */
    private static boolean canBeFound(
            ConversationEntryRepository.DeletedQuestion question, LaneAction post, String deliveryKey) {
        // Without the thread, the read would miss the reply and take it for gone.
        return (question.parentEntryId() == null || question.threadTs() != null)
                && DeliveryKeys.isSentWithMessage(deliveryKey)
                // The reply is not younger than the end of its post.
                && post.updatedAt().plus(DELETED_WITH_QUESTION).isAfter(question.deletedAt());
    }

    private ActionRequest request(
            long workspaceId, long accountId, String key, String deliveryKey, Payload payload, Instant sourceTime) {
        return new ActionRequest(
                SlackMessageAdapter.POST,
                workspaceId,
                key,
                key,
                deliveryKey,
                mapper.valueToTree(payload),
                accountId,
                MAX_ATTEMPTS,
                null,
                null,
                new RestoreScope.SourceTime(sourceTime));
    }
}
