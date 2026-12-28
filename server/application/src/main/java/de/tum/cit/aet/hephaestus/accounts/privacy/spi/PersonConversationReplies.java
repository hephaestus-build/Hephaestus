package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor.ExternalDelivery;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Hephaestus's Slack replies that a person's erasure accounts for: the ones that may hold the words of a conversation
 * copy that it selects (#5440), and every answer in the person's own DM (#5842). A reply leaves Hephaestus only when a
 * Slack turn ends done, and it can hold only what its final attempt claimed.
 */
public interface PersonConversationReplies {
    /** The turn that claimed a conversation copy, and when. */
    record Claim(UUID turnId, Instant claimedAt) {}

    /**
     * The locator of the Slack reply that may hold each claim's words, for claims of one workspace. A claim whose turn
     * posted no such reply is absent: its words stay in Hephaestus, which the erasure redacts.
     */
    Map<Claim, String> slackReplies(long workspaceId, Collection<Claim> claims);

    /**
     * Answers in the account's own Slack DMs and the messages that its feedback copies name. A redacted answer
     * is included: its message is still in Slack. Each one that Slack confirmed has its own locator. The ones that
     * Slack may hold without having confirmed them share one {@link SlackReplyDeletion#UNCONFIRMED} line for each DM.
     */
    List<ExternalDelivery> answersForErasure(@Nullable Long accountId, List<ExternalDelivery> copies);
}
