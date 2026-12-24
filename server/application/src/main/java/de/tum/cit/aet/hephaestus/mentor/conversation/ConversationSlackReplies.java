package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.Kind;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys.SlackKind;
import de.tum.cit.aet.hephaestus.delivery.action.LaneAction;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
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

    /** How long a reply whose post may have reached Slack waits before the history is read. */
    public static final Duration REREAD = Duration.ofMinutes(1);

    /** Covers sends and the history reads that resolve unknown outcomes. */
    static final int MAX_ATTEMPTS = 3;

    /** A deleted question takes its reply out of Slack when Slack posted the reply less than this long ago. */
    static final Duration DELETED_WITH_QUESTION = Duration.ofHours(24);

    /** About a day of attempts under the outbox's backoff. */
    private static final int MAX_DELETE_ATTEMPTS = 30;

    private static final String REPLY = "slack_reply:";
    private static final String ANSWER_DELETE = "slack_answer_delete:";
    private static final String DIGEST = "slack_digest:";

    /**
     * What an action posts.
     *
     * @param turnId the turn whose reply it is; {@code null} on a note of the retired weekly digest
     * @param reply where the reply goes; {@code null} on a note of the retired weekly digest
     */
    public record Payload(
            UUID entryId, @Nullable UUID turnId, @Nullable ReplyRoute reply) {}

    public record ReplyRoute(
            String team, String channel, @Nullable String threadTs, String sourceTs, SlackKind kind) {}

    /**
     * The payload of a {@link ActionKind#SLACK_ANSWER_DELETE} action.
     *
     * @param locator the answer, in the form of {@link SlackReplyDeletion#MESSAGE}
     */
    public record AnswerDeletion(String locator) {}

    private final ConversationEntryRepository entries;
    private final ConversationSlackMessages messages;
    private final AgentActions actions;
    private final ObjectMapper mapper;
    private final OwnerScope owners;
    private final ConnectionQueries connections;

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

    /** How a post stands, as its action shows it; {@code null} without an action. */
    public static ConversationEntry.@Nullable SlackDelivery delivery(@Nullable LaneAction post) {
        if (post == null) return null;
        return switch (post.state()) {
            case PROPOSED, ADMITTED -> ConversationEntry.SlackDelivery.PENDING;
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
                new Payload(questionId, turn.getId(), route),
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
     * out of Slack: {@link AgentActions#forgetEnded} waits for a send that is ending, so either this finds the
     * timestamp of the reply, or the send ends later and finds the question erased. A question that stays can still be
     * deleted later, so the timestamp of its forgotten reply moves to its answer.
     */
    private void forget(long workspaceId, Collection<UUID> ids) {
        if (ids.isEmpty()) return;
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
        var receipts = actions.forgetEnded(workspaceId, keys);
        // An event can name the answer without its question: one event holds at most 100 entries of a deletion.
        var questions =
                Stream.concat(ids.stream(), takenBack.stream()).distinct().toList();
        receipts.forEach((key, receipt) -> {
            String ts = timestamp(receipt);
            if (!key.startsWith(REPLY) || ts.isEmpty()) return;
            messages.turnForQuestion(workspaceId, entryOf(key))
                    .ifPresent(turn -> messages.linkTakenBack(workspaceId, turn.getId(), ts));
        });
        for (var question : entries.findDeletedSlackQuestions(workspaceId, questions)) {
            String receipt = receipts.get(replyKey(question.id()));
            String ts = question.answerTs();
            // The note of a failed turn can have no answer that keeps its timestamp.
            if (ts == null && receipt != null) ts = timestamp(receipt);
            if (ts != null) deleteFromSlack(workspaceId, question, ts);
        }
    }

    private String timestamp(String receipt) {
        return mapper.readTree(receipt).path("ts").asString("");
    }

    private void deleteFromSlack(long workspaceId, ConversationEntryRepository.DeletedQuestion question, String ts) {
        Instant posted = SlackMessageTime.toInstant(ts);
        // By the time of the delete: this can run much later.
        if (posted == null || !posted.plus(DELETED_WITH_QUESTION).isAfter(question.deletedAt())) return;
        // A disconnect erases the questions that nobody deleted. This can run after the next connect.
        if (connections
                .activeSince(workspaceId, IntegrationKind.SLACK)
                .filter(question.deletedAt()::isBefore)
                .isPresent()) return;
        String key = ANSWER_DELETE + question.id();
        String locator = SlackReplyDeletion.locator(
                question.teamId(), question.channelId(), ts, question.id().toString());
        actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.SLACK_ANSWER_DELETE,
                workspaceId,
                key,
                key,
                mapper.valueToTree(new AnswerDeletion(locator)),
                new ActionRequest.Options(
                        question.accountId(), MAX_DELETE_ATTEMPTS, null, null, RestoreScope.NotNeeded.INSTANCE)));
    }

    private ActionRequest request(
            long workspaceId, long accountId, String key, String deliveryKey, Payload payload, Instant sourceTime) {
        return new ActionRequest(
                ActionKind.SLACK_POST,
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
