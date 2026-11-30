package de.tum.cit.aet.hephaestus.conversation.spi;

import de.tum.cit.aet.hephaestus.conversation.ConversationEntry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Snapshots of the conversations of the conversation ledger and their entries; no returned value is a managed entity. */
public interface ConversationAccess {

    /** Serializes a sandbox claim or write with removal from the history it can read. */
    void shareHistory(long workspaceId, long accountId);

    /**
     * Shares the workspace's context fence ({@code ConversationContextFence}) until the transaction ends, without
     * waiting; {@code false} while an erasure of what its turns read holds it.
     */
    boolean tryShareContext(long workspaceId);

    /** The main conversation and all forks whose history this owner can search. */
    List<UUID> treeIds(long workspaceId, long accountId);

    /** The account whose conversation it is. */
    long accountId(long workspaceId, UUID conversationId);

    /** The account whose conversation it is; empty when the workspace has no such conversation. */
    Optional<Long> findAccountId(long workspaceId, UUID conversationId);

    /**
     * The user question or the system digest that started the turn.
     *
     * @throws IllegalStateException when the turn has neither
     */
    LedgerEntry stimulus(long workspaceId, UUID turnId);

    /** The digest entry of the turn, also when it is erased. */
    Optional<LedgerEntry> digest(long workspaceId, UUID turnId);

    /** Whether the turn has a message from Hephaestus that is not erased. */
    boolean answered(long workspaceId, UUID turnId);

    record LedgerEntry(
            UUID id,
            ConversationEntry.Kind kind,
            boolean redacted,
            @Nullable JsonNode payload) {}
}
