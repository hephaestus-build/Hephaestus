package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.actions.action.ActionRequest;
import de.tum.cit.aet.hephaestus.actions.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.LaneAction;
import de.tum.cit.aet.hephaestus.actions.action.RestoreScope;
import de.tum.cit.aet.hephaestus.actions.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.actions.action.Wanted;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Asks the outbox to take an answer out of Slack. {@link SlackReplyRemoval} carries it out. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SlackReplyRemovals {
    /** A deleted question takes its answer out of Slack when Slack posted the answer less than this long ago. */
    static final Duration DELETED_WITH_QUESTION = Duration.ofHours(24);

    private static final Set<ActionState> ENDED =
            Set.of(ActionState.DONE, ActionState.UNCERTAIN, ActionState.FAILED, ActionState.CANCELLED);

    /** About a day of attempts under the outbox's backoff. */
    private static final int MAX_DELETE_ATTEMPTS = 30;

    /** Enough attempts at the longest backoff to last until the removal for a person's erasure expires. */
    private static final int MAX_ERASURE_ATTEMPTS = 1_000;

    private static final String REPLY = "slack_reply:";

    /**
     * What an action takes back: an answer that goes with its question, or one that goes for a person's erasure.
     *
     * @param entryId the answer, or the question for one of an earlier release
     * @param removal the answer that goes with its question; {@code null} for a person's erasure
     * @param erased the locator of the answer that goes for a person's erasure; {@code null} on every other action
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Payload(
            UUID entryId,
            @Nullable Removal removal,
            @Nullable String erased) {}

    /**
     * The answer to a question that its author deleted.
     *
     * @param threadTs the Slack thread that holds it; {@code null} at the top level of the direct message
     * @param after the Slack timestamp that the answer follows
     * @param ts the Slack timestamp of the answer; {@code null} when only the direct message can tell whether it holds one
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
            Instant at = SlackTs.toInstant(posted);
            return at != null && at.plus(DELETED_WITH_QUESTION).isAfter(questionDeletedAt);
        }
    }

    private final AgentActions actions;
    private final ActionRevisions revisions;
    private final ObjectMapper mapper;

    public static String replyKey(UUID id) {
        return REPLY + id;
    }

    /** The answer or question that a removal's key names. */
    static UUID entryOf(String idempotencyKey) {
        return UUID.fromString(idempotencyKey.substring(idempotencyKey.indexOf(':') + 1));
    }

    Payload payload(JsonNode payload) {
        return mapper.treeToValue(payload, Payload.class);
    }

    /**
     * Takes an answer out of Slack for a person's erasure, until {@code expiresAt}. The action names no account, so it
     * stays when the account goes.
     *
     * @param post the ended action of the answer, if the outbox still has it
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseReply(
            long workspaceId, UUID questionId, String locator, @Nullable LaneAction post, Instant expiresAt) {
        String key = replyKey(questionId);
        // The key that the message carries. Without the action of its post, nobody knows it.
        String deliveryKey = Optional.ofNullable(post)
                .flatMap(row -> actions.deliveryKey(workspaceId, row.id()))
                .orElse(key);
        remove(
                workspaceId,
                key,
                deliveryKey,
                new Payload(questionId, null, locator),
                null,
                MAX_ERASURE_ATTEMPTS,
                expiresAt);
    }

    /**
     * Takes a personal session's answer out of Slack after the person deleted the question. The id of its action names the answer,
     * as in the locator that a person's erasure uses.
     *
     * @param removal names the answer by its Slack timestamp, or has none when Slack did not confirm the answer
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void removeMentorAnswer(long workspaceId, long accountId, UUID answer, Removal removal) {
        if (removal.ts() != null && !removal.reaches(removal.ts())) return;
        String key = replyKey(answer);
        // A removal is asked for once.
        if (actions.byKeys(workspaceId, List.of(key)).containsKey(key)) return;
        remove(workspaceId, key, key, new Payload(answer, removal, null), accountId, MAX_DELETE_ATTEMPTS, null);
    }

    /**
     * Refuses an answer that the session removed before it arrived. The removal of an answer that never comes has nothing
     * to do, so it ends at once. Its row says that the answer is gone.
     *
     * @param name {@code SlackNoticeActions.answerName}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void refuseMentorAnswer(long workspaceId, long accountId, String name) {
        var id = unknownAnswer(workspaceId, name);
        String key = replyKey(id);
        if (actions.byKeys(workspaceId, List.of(key)).containsKey(key)) return;
        remove(workspaceId, key, key, new Payload(id, null, null), accountId, 1, null);
        actions.withdrawWithKeyPrefix(workspaceId, key);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean refusesMentorAnswer(long workspaceId, String name) {
        String key = replyKey(unknownAnswer(workspaceId, name));
        return actions.byKeys(workspaceId, List.of(key)).containsKey(key);
    }

    private static UUID unknownAnswer(long workspaceId, String name) {
        return UUID.nameUUIDFromBytes((workspaceId + "/" + name).getBytes(StandardCharsets.UTF_8));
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
}
