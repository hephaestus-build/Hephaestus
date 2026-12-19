package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonConversationReplies;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor.ExternalDelivery;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Names the Slack reply that may hold a claimed copy's words. The rule reads only rows that a redaction keeps: the
 * turn, the DM recorded on its question when the send was admitted (else its conversation's Slack DM), the
 * {@code slack_ts} of the reply and the question, and the question's entry id, which the reply carries as metadata.
 * The post's outbox row is gone once the question is redacted, while the reply stays in Slack.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConversationSlackReplyLocators implements PersonConversationReplies {
    /**
     * The posted messages of Hephaestus among the rows {@code t}: each has a Slack timestamp. {@code q} is the question
     * or the retired weekly digest that the post carries as metadata, and {@code m} the main conversation.
     */
    static final String POSTED = "conversation_entry t"
            + " JOIN conversation_entry q ON q.turn_id=t.turn_id AND q.workspace_id=t.workspace_id"
            + " AND q.kind IN ('USER','DIGEST') AND t.kind IN ('ANSWER','DIGEST') AND t.slack_ts IS NOT NULL"
            + " JOIN conversation c ON c.id=t.conversation_id AND c.workspace_id=t.workspace_id"
            + " JOIN conversation m ON m.id=COALESCE(c.parent_conversation_id,c.id) AND m.workspace_id=c.workspace_id";

    /** What {@link #delivery} reads of a {@link #POSTED} row: the recorded DM of the post, else the conversation's. */
    static final String POSTED_ROW = "jsonb_build_object('workspaceId',t.workspace_id,'ts',t.slack_ts,'question',q.id,"
            + "'main',m.id,'team',CASE WHEN q.slack_post_team_id IS NULL OR q.slack_post_channel_id IS NULL"
            + " THEN m.slack_team_id ELSE q.slack_post_team_id END,"
            + "'channel',CASE WHEN q.slack_post_team_id IS NULL OR q.slack_post_channel_id IS NULL"
            + " THEN m.slack_channel_id ELSE q.slack_post_channel_id END)::text";

    private final ConversationTurnRepository turns;
    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;
    private final NamedParameterJdbcTemplate jdbc;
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
    public List<ExternalDelivery> ownAnswers(long accountId) {
        return jdbc.query(
                "SELECT " + POSTED_ROW + " FROM " + POSTED + " WHERE t.conversation_id IN ("
                        + ConversationPersonDataCatalog.OWN_CONVERSATIONS
                        + ") ORDER BY t.workspace_id,t.created_at,t.id",
                Map.of("account", accountId),
                (rs, row) -> delivery(mapper.readTree(Objects.requireNonNull(rs.getString(1)))));
    }

    /** The message that a {@link #POSTED_ROW} names. */
    static ExternalDelivery delivery(JsonNode row) {
        var channel = row.path("channel");
        return new ExternalDelivery(
                row.path("workspaceId").asLong(),
                channel.isString()
                        ? posted(
                                dm(row.path("team").asString(), channel.asString()),
                                row.path("ts").asString(),
                                row.path("question").asString())
                        : cleared(row.path("main").asString()));
    }

    private static String dm(String team, String channel) {
        return "slack:" + team + "/" + channel;
    }

    private static String posted(String dm, String ts, String question) {
        return dm + "/" + ts + "?question=" + question;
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
        if (team == null || channel == null) {
            Conversation main = conversation.isThread()
                    ? conversations
                            .findByIdAndWorkspaceId(conversation.rootId(), workspaceId)
                            .orElseThrow()
                    : conversation;
            team = main.getSlackTeamId();
            channel = main.getSlackChannelId();
            if (team == null || channel == null)
                return Optional.of(
                        cleared(Objects.requireNonNull(main.getId()).toString()));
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
                    posted(dm, reply.get(), question.getId().toString()));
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
