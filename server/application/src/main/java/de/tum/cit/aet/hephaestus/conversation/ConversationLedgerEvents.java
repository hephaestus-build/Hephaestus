package de.tum.cit.aet.hephaestus.conversation;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.conversation.spi.PersonalConversationChange;
import de.tum.cit.aet.hephaestus.core.event.ContentFree;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * What the ledger publishes inside the writing transaction. A listener that tells clients about a change listens
 * after commit, so nothing is shown before it is stored. The events carry ids and a turn's status and surface; a
 * reader loads the rows.
 */
public final class ConversationLedgerEvents {

    private ConversationLedgerEvents() {}

    /**
     * The ledger took back a running attempt outside the lease reaper, for example to merge two conversations of an
     * absorbed account. The attempt's feedback claims are due their receipts, as for an expired lease.
     * Published in the transaction that takes it back; a listener reads the turn.
     */
    public record AttemptTakenBack(
            long workspaceId,
            UUID turnId,
            int attempt,
            @ContentFree @Nullable JsonNode admission,
            Instant startedAt,
            Instant lostAt) {}

    /** One ledger change, as {@link ConversationLedgerNotifications} carries it between processes. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = TurnChanged.class, name = "turn"),
        @JsonSubTypes.Type(value = EntryChanged.class, name = "entry"),
        @JsonSubTypes.Type(value = ReadChanged.class, name = "read"),
        @JsonSubTypes.Type(value = ContextChanged.class, name = "context"),
        @JsonSubTypes.Type(value = ProgressChanged.class, name = "progress"),
        @JsonSubTypes.Type(value = ScopeChanged.class, name = "scope"),
        @JsonSubTypes.Type(value = PersonalChanged.class, name = "personal"),
        @JsonSubTypes.Type(value = PersonalScopeChanged.class, name = "personal-scope"),
    })
    public sealed interface LedgerChanged {}

    public record PersonalChanged(PersonalConversationChange change) implements LedgerChanged {}

    /** A deletion raised the generation of the person's own conversation. */
    public record PersonalScopeChanged(long accountId) implements LedgerChanged {}

    /**
     * Data of the workspace that a Hephaestus turn may have staged changed: a person was erased, chose not to have AI read
     * their work, or a repository was hidden or no longer monitored. The server revokes the conversation sandboxes
     * of the workspace, so no running turn reads a copy that is no longer allowed.
     *
     * @param accountIds the accounts whose conversations read what changed, or {@code null} for every account of the
     *     workspace: only their sandboxes, partial answers and streams change
     */
    public record ContextChanged(long workspaceId, @Nullable List<Long> accountIds) implements LedgerChanged {
        public ContextChanged {
            accountIds = accountIds == null ? null : List.copyOf(accountIds);
        }

        public ContextChanged(long workspaceId) {
            this(workspaceId, null);
        }

        /** Whether the change reaches this account's conversations. */
        public boolean reaches(long accountId) {
            List<Long> accounts = accountIds;
            return accounts == null || accounts.contains(accountId);
        }
    }

    /** Removal changes the scope of the owner's entire conversation tree. */
    public record ScopeChanged(long workspaceId, long accountId) implements LedgerChanged {}

    /** Revokes the sandboxes while the conversation ids still exist. Delivered in the deletion transaction. */
    public record TreeDeleting(long workspaceId, List<UUID> conversationIds) {}

    /** Entries of one conversation were appended, or their text, vote or redaction changed. */
    public record EntryChanged(long workspaceId, UUID conversationId, long accountId, List<UUID> entryIds)
            implements LedgerChanged {

        /** A notification payload stays below PostgreSQL's 8000-byte limit with this many entry ids. */
        static final int MAX_IDS = 100;

        /** The events for these entries of one conversation, as many as the notification limit needs. */
        static List<EntryChanged> of(long workspaceId, UUID conversationId, long accountId, List<UUID> entryIds) {
            List<EntryChanged> changes = new ArrayList<>();
            for (int from = 0; from < entryIds.size(); from += MAX_IDS) {
                changes.add(new EntryChanged(
                        workspaceId,
                        conversationId,
                        accountId,
                        List.copyOf(entryIds.subList(from, Math.min(entryIds.size(), from + MAX_IDS)))));
            }
            return changes;
        }
    }

    /**
     * The developer read their main conversation further: its read marker moved to {@code lastReadAt}.
     *
     * @param accountId the developer's account, whose streams learn of it
     */
    public record ReadChanged(long workspaceId, UUID conversationId, long accountId, Instant lastReadAt)
            implements LedgerChanged {}

    /**
     * One frame of a running attempt's partial answer, which only memory keeps ({@link ConversationTurnProgress}). The frames
     * of one update carry its JSON in order, so each notification stays below PostgreSQL's 8000-byte limit. No frame is
     * stored, so a partial answer writes no row and no write-ahead log.
     *
     * @param sequence the update the frame belongs to
     * @param index the frame's place in its update, from {@code 0}
     * @param count how many frames the update has
     * @param accountId the developer's account, whose streams learn of it
     * @param data a part of the update's UTF-8 JSON, Base64-encoded
     */
    public record ProgressChanged(
            long workspaceId,
            UUID conversationId,
            long accountId,
            UUID turnId,
            ConversationTurn.Surface surface,
            int attempt,
            long scopeEpoch,
            long sequence,
            int index,
            int count,
            String data)
            implements LedgerChanged {}

    /**
     * A turn was submitted, claimed, stopped, ended or requeued, or its partial answer changed.
     *
     * @param accountId the developer's account, whose streams learn of it
     * @param attempt the turn's latest attempt, {@code 0} before its first claim; a requeued turn names the attempt
     *     that lost its lease
     */
    public record TurnChanged(
            long workspaceId,
            UUID conversationId,
            long accountId,
            UUID turnId,
            ConversationTurn.Status status,
            ConversationTurn.Surface surface,
            int attempt)
            implements LedgerChanged {

        static TurnChanged of(ConversationTurn turn) {
            return new TurnChanged(
                    turn.getWorkspaceId(),
                    turn.getConversationId(),
                    turn.getAccountId(),
                    turn.getId(),
                    turn.getStatus(),
                    turn.getSurface(),
                    turn.getAttempt());
        }
    }
}
