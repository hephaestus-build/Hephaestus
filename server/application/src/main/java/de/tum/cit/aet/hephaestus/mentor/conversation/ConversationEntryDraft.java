package de.tum.cit.aet.hephaestus.mentor.conversation;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * What a caller appends to a conversation; the ledger assigns the id, the sequence number and the time.
 *
 * @param text the message's own words, without the quotes in its link calls, or the text of a non-message entry
 * @param basisId the basis of the attempt that wrote the entry ({@link ConversationEntry#getBasisId}); {@code null} for a
 *     question or a digest
 */
public record ConversationEntryDraft(
        ConversationEntry.Kind kind,
        ConversationEntry.Surface surface,
        String text,
        @Nullable JsonNode payload,
        @Nullable UUID turnId,
        @Nullable String requestId,
        @Nullable String slackTs,
        @Nullable UUID basisId) {

    public ConversationEntryDraft(
            ConversationEntry.Kind kind,
            ConversationEntry.Surface surface,
            String text,
            @Nullable JsonNode payload,
            @Nullable UUID turnId,
            @Nullable String requestId,
            @Nullable String slackTs) {
        this(kind, surface, text, payload, turnId, requestId, slackTs, null);
    }

    /** Search indexes only the message itself. A link's words need a fresh check when the reader opens the answer. */
    String searchText() {
        return kind.isMessage() ? text : "";
    }

    /** The same draft, written by the attempt whose basis this is. */
    public ConversationEntryDraft withBasis(UUID basis) {
        return new ConversationEntryDraft(kind, surface, text, payload, turnId, requestId, slackTs, basis);
    }

    static ConversationEntryDraft question(
            ConversationEntry.Surface surface, String text, UUID turnId, String requestId, @Nullable String slackTs) {
        return new ConversationEntryDraft(ConversationEntry.Kind.USER, surface, text, null, turnId, requestId, slackTs);
    }
}
