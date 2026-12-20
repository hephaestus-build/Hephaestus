package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonConversationReplies;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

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
    private final ConversationTurnRepository turns;
    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;

    @Override
    @Transactional(readOnly = true)
    public Map<Claim, String> slackReplies(long workspaceId, Collection<Claim> claims) {
        var replies = new LinkedHashMap<Claim, String>();
        for (var claim : claims) locator(workspaceId, claim).ifPresent(locator -> replies.put(claim, locator));
        return replies;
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
            if (channel == null) return Optional.of("slack:conversation/" + main.getId());
        }
        String dm = "slack:" + team + "/" + channel;
        // The reply carries the question's entry id as Slack metadata, the one match that holds whichever DM a fallback
        // names.
        var reply = entries
                .findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        workspaceId, turn.getId(), ConversationEntry.Kind.ANSWER)
                .stream()
                .map(ConversationEntry::getSlackTs)
                .filter(Objects::nonNull)
                .findFirst();
        if (reply.isPresent()) return Optional.of(dm + "/" + reply.get() + "?question=" + question.getId());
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
