package de.tum.cit.aet.hephaestus.mentor.conversation;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Searches the messages of a conversation and its threads. Callers authorize the developer before they call. */
public interface ConversationSearch {
    /** The most hits {@code search_conversation} returns. */
    int MAX_SEARCH_HITS = 20;

    enum SearchScope {
        MAIN,
        /** The conversation the search runs in. */
        THIS,
        /** The main conversation and all its threads. */
        ALL,
    }

    /**
     * What {@code search_conversation} asks for.
     *
     * @param query websearch syntax; {@code null} or blank lists the newest messages
     * @param limit capped at {@link #MAX_SEARCH_HITS}
     */
    record SearchQuery(
            @Nullable String query,
            SearchScope scope,
            @Nullable Instant before,
            @Nullable Instant after,
            int limit) {
        public SearchQuery {
            if (query != null && query.isBlank()) query = null;
        }
    }

    record SearchHit(
            UUID entryId,
            UUID conversationId,
            Instant createdAt,
            ConversationEntry.Surface surface,
            ConversationEntry.Kind kind,
            String excerpt) {}

    /**
     * {@code search_conversation} of a turn's started attempt: {@link #search} in the turn's conversation, over the
     * surfaces the turn can read ({@link ConversationTurn.Surface#readable}), with each hit
     * bound to the attempt's basis before the hits leave ({@link ConversationBasis}). It reads under a shared lock of
     * the tree's main conversation row, as the turn's context does, so no redaction commits between the read and the
     * binding. An attempt that started before attempts recorded their basis has none: it searches unbound, and what it
     * stores has unknown sources ({@link ConversationEntryRepository#UNPROVEN}).
     */
    List<SearchHit> searchForTurn(long workspaceId, UUID turnId, SearchQuery search);

    /**
     * Full-text search over the entries on these surfaces of a conversation tree ({@link
     * ConversationEntryRepository#searchByWorkspaceId}). It reads in the caller's transaction, if there is one: {@link
     * #searchForTurn} holds the tree's lock through it.
     */
    List<SearchHit> search(
            long workspaceId, UUID conversationId, SearchQuery search, Set<ConversationEntry.Surface> surfaces);
}
