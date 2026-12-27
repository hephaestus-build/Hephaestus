package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationReplies;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSlackReplies;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Names the Slack reply that may hold a claimed copy's words. The rule reads only rows that a redaction keeps: the
 * turn, the DM recorded on its question when the send was admitted (else its conversation's Slack DM), the
 * {@code slack_ts} of the reply and the question, and the question's entry id, which the reply carries as metadata.
 * The outbox cannot name it: once the question is redacted, the row of the post is gone or is the row of the removal,
 * while the reply can stay in Slack.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConversationSlackReplyLocators implements PersonConversationReplies {
    /**
     * How long a send under way is expected to end by itself. An erasure waits for it an hour longer, so the clocks of
     * the server and the database cannot drop one between the wait and the list.
     */
    private static final Duration UNDER_WAY = Duration.ofHours(23);

    private final ConversationTurnRepository turns;
    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;
    private final AgentActions actions;
    private final ObjectMapper mapper;

    @Override
    @Transactional(readOnly = true)
    public Map<Claim, String> slackReplies(long workspaceId, Collection<Claim> claims) {
        var replies = new LinkedHashMap<Claim, String>();
        for (var claim : claims) locator(workspaceId, claim).ifPresent(locator -> replies.put(claim, locator));
        return replies;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ExternalDelivery> answersForErasure(@Nullable Long accountId, List<ExternalDelivery> copies) {
        var posted = new ArrayList<JsonNode>();
        if (accountId != null) posted.addAll(json(entries.findOwnPostedAnswers(accountId)));
        // A selected feedback copy can name an answer in a teammate's DM.
        var questions = new TreeMap<Long, List<UUID>>();
        for (var copy : copies)
            questions
                    .computeIfAbsent(copy.workspaceId(), _ -> new ArrayList<>())
                    .add(SlackReplyDeletion.questionOf(copy.locator()));
        var selected = Set.copyOf(copies);
        questions.forEach((workspace, ids) -> json(entries.findPostedAnswers(workspace, ids)).stream()
                .filter(row -> selected.contains(delivery(row)))
                .forEach(posted::add));
        var unlinked = accountId == null ? List.<JsonNode>of() : json(entries.findOwnUnlinkedAnswers(accountId));
        return Stream.concat(copies.stream(), answers(posted, unlinked, actions).stream())
                .distinct()
                .toList();
    }

    static List<ExternalDelivery> answers(List<JsonNode> posted, List<JsonNode> unlinked, AgentActions actions) {
        var recorded = posted.stream()
                .filter(row ->
                        row.path("recorded").asBoolean() && row.path("after").isString());
        var candidates = Stream.concat(unlinked.stream(), recorded).toList();
        return Stream.concat(
                        posted.stream().map(ConversationSlackReplyLocators::delivery),
                        unconfirmed(candidates, actions).stream())
                .distinct()
                .toList();
    }

    private List<JsonNode> json(List<String> rows) {
        return rows.stream().map(mapper::readTree).toList();
    }

    /**
     * One line for each DM with answers that Slack may hold without having confirmed them, including a possible earlier post.
     * A first post can still confirm delivery. List an earlier possible write even while a retry or restore check runs.
     * Earlier versions could end an unconfirmed post as failed or cancelled. Keep it on the list if its outcome
     * is unknown. Without a receipt, a missing outbox row also counts.
     */
    private static List<ExternalDelivery> unconfirmed(List<JsonNode> candidates, AgentActions actions) {
        record Dm(long workspaceId, String name) {}
        var questions = new TreeMap<Long, Map<String, JsonNode>>();
        for (var row : candidates)
            questions
                    .computeIfAbsent(row.path("workspaceId").asLong(), _ -> new LinkedHashMap<>())
                    .put(
                            ConversationSlackReplies.replyKey(
                                    UUID.fromString(row.path("question").asString())),
                            row);
        Instant overdue = Instant.now().minus(UNDER_WAY);
        var dms = new LinkedHashMap<Dm, List<String>>();
        questions.forEach((workspace, rows) -> {
            var sends = actions.byKeys(workspace, rows.keySet());
            rows.forEach((key, row) -> {
                var send = sends.get(key);
                // A receipt or a removal settles one post. Only the action records permission for a second post.
                boolean repeated = send != null && send.answerRepeated();
                if (row.has("ts") && !repeated) return;
                boolean possible = repeated
                        || send == null
                        || (send.wanted() == Wanted.GONE
                                ? send.state() != ActionState.DONE
                                : switch (send.state()) {
                                    case UNCERTAIN, DONE -> true;
                                    case EXECUTING ->
                                        send.earlierWrite() || send.createdAt().isBefore(overdue);
                                    case ADMITTED, FAILED, CANCELLED -> send.unproven();
                                });
                if (possible)
                    dms.computeIfAbsent(
                                    new Dm(
                                            workspace,
                                            dm(
                                                    row.path("team").asString(),
                                                    row.path("channel").asString())),
                                    _ -> new ArrayList<>())
                            .add(row.path("after").asString());
            });
        });
        return dms.entrySet().stream()
                .map(dm -> new ExternalDelivery(
                        dm.getKey().workspaceId(),
                        dm.getKey().name() + "?after=" + Collections.min(dm.getValue()) + "&answers="
                                + dm.getValue().size()))
                .toList();
    }

    /** The message that a {@link ConversationEntryRepository#POSTED_ROW} names. */
    static ExternalDelivery delivery(JsonNode row) {
        var channel = row.path("channel");
        return new ExternalDelivery(
                row.path("workspaceId").asLong(),
                channel.isString()
                        ? posted(
                                row.path("team").asString(),
                                channel.asString(),
                                row.path("ts").asString(),
                                row.path("question").asString(),
                                row.path("recorded").asBoolean())
                        : cleared(row.path("main").asString()));
    }

    private static String dm(String team, String channel) {
        return "slack:" + team + "/" + channel;
    }

    private static String posted(String team, String channel, String ts, String question, boolean recorded) {
        return SlackReplyDeletion.locator(team, channel, ts, question)
                + (recorded ? "" : SlackReplyDeletion.DM_UNRECORDED);
    }

    /** A disconnect cleared the DM of a reply that was sent before its DM was recorded. */
    private static String cleared(String mainConversation) {
        return "slack:conversation/" + mainConversation;
    }

    private Optional<String> locator(long workspaceId, Claim claim) {
        var found = turns.findByIdAndWorkspaceId(claim.turnId(), workspaceId);
        if (found.isEmpty()) return Optional.empty();
        ConversationTurn turn = found.get();
        // A stopped, failed or lost attempt posts no feedback words to Slack, and a retry's reply holds only its own
        // claims.
        var started = turn.getStartedAt();
        if (turn.getSurface() != ConversationTurn.Surface.SLACK
                || turn.getStatus() != ConversationTurn.Status.DONE
                || started == null
                || claim.claimedAt().isBefore(started)) return Optional.empty();
        Conversation conversation = conversations
                .findByIdAndWorkspaceId(turn.getConversationId(), workspaceId)
                .orElseThrow();
        ConversationEntry question = entries.findStimulus(workspaceId, turn.getId());
        // The DM recorded before the send names where the reply went, whatever moved or cleared the conversation's DM
        // since. A reply sent before it was recorded falls back to the conversation's DM of now.
        String team = question.getSlackPostTeamId();
        String channel = question.getSlackPostChannelId();
        boolean recorded = team != null && channel != null;
        if (team == null || channel == null) {
            Conversation main = conversation.isThread()
                    ? conversations
                            .findByIdAndWorkspaceId(conversation.rootId(), workspaceId)
                            .orElseThrow()
                    : conversation;
            team = main.getSlackTeamId();
            channel = main.getSlackChannelId();
            if (team == null || channel == null)
                return Optional.of(cleared(Objects.requireNonNull(main.getId()).toString()));
        }
        String dm = dm(team, channel);
        // The reply carries the question's entry id as Slack metadata, the one match that holds whichever DM a fallback
        // names.
        var reply = entries
                .findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        workspaceId, turn.getId(), ConversationEntry.Kind.ANSWER)
                .stream()
                .map(ConversationEntry::getSlackTs)
                .filter(Objects::nonNull)
                .findFirst();
        if (reply.isPresent())
            return Optional.of(
                    posted(team, channel, reply.get(), question.getId().toString(), recorded));
        // No reply timestamp was saved: Slack did not confirm the post, or an erasure redacted the answer first. If
        // Slack has the reply, it follows the question, in the question's thread or at the DM's top level.
        UUID parent = conversation.getParentEntryId();
        String thread = parent == null
                ? null
                : entries.findByIdAndWorkspaceId(parent, workspaceId)
                        .map(ConversationEntry::getSlackTs)
                        .orElse(null);
        return Optional.of(dm + "?after=" + question.getSlackTs() + (thread == null ? "" : "&thread=" + thread)
                + "&question=" + question.getId());
    }
}
