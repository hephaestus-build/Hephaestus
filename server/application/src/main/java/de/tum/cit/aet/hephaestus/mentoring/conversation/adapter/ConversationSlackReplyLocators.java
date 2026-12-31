package de.tum.cit.aet.hephaestus.mentoring.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.actions.action.ActionState;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.actions.action.Wanted;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationSlackReplies;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

final class ConversationSlackReplyLocators {
    private ConversationSlackReplyLocators() {}

    private static final Duration UNDER_WAY = Duration.ofHours(23);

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
}
