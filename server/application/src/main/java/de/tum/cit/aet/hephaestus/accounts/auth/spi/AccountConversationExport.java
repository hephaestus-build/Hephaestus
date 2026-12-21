package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The account's own messages in every conversation, with and without a workspace, Hephaestus's replies without link quotes and its weekly digests (GDPR Art. 15(1)).
 * Raw tool results stay out: they are where other people's data enters a conversation, which Art. 15(4) protects.
 * Redacted messages stay out too, as does a reply that showed feedback frozen by another person's erasure (#5622).
 */
public interface AccountConversationExport {
    List<Message> messages(long accountId);

    /**
     * @param workspace {@code null} for the person's own conversation, which has no workspace
     * @param author {@code USER} for the account's own words, {@code ANSWER} for a reply, {@code DIGEST} for a digest
     */
    record Message(
            @Nullable String workspace,
            UUID conversationId,
            String surface,
            String author,
            String text,
            Instant writtenAt,
            @Nullable Instant editedAt) {}
}
