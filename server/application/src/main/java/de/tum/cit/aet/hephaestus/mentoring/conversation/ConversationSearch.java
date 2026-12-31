package de.tum.cit.aet.hephaestus.mentoring.conversation;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Searches the messages of a conversation and its threads. Callers authorize the developer before they call. */
public interface ConversationSearch {
    /** The most messages {@code search_conversation} returns, the ones around a hit included. */
    int MAX_SEARCH_HITS = 20;

    /** How many messages a search for words adds before a hit, and how many after it. */
    int MESSAGES_AROUND_HIT = 3;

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
        private static final Pattern OPERATOR =
                Pattern.compile("\"|(?:^|\\s)-|(?:^|\\s)or(?:\\s|$)", Pattern.CASE_INSENSITIVE);

        public SearchQuery {
            if (query != null && query.isBlank()) query = null;
        }

        /**
         * The same search for a message with any of the words. PostgreSQL asks for all of them, and no message says
         * "retries" and "retry" and "September". A query with an operator stays as it is.
         */
        SearchQuery anyWord() {
            return query == null || OPERATOR.matcher(query).find()
                    ? this
                    : new SearchQuery(String.join(" OR ", query.strip().split("\\s+")), scope, before, after, limit);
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
     * surfaces the turn can read ({@link ConversationTurn.Surface#readable}), without the turn's own question, with each hit
     * bound to the attempt's basis before the hits leave ({@link ConversationBasis}). It reads under a shared lock of
     * the tree's main conversation row, as the turn's context does, so no redaction commits between the read and the
     * binding. An attempt that started before attempts recorded their basis has none: it searches unbound, and what it
     * stores has unknown sources ({@link ConversationEntryRepository#UNPROVEN}).
     */
    List<SearchHit> searchForTurn(long workspaceId, UUID turnId, SearchQuery search);

    /**
     * Full-text search over the entries on these surfaces of a conversation tree ({@link
     * ConversationEntryRepository#searchByWorkspaceId}). A search for words finds the messages with any of them, best
     * match first, each with the messages around it in the order of the conversation: what a person concluded often
     * stands two messages after the words that they remember. It reads in the caller's transaction, if there is one: {@link
     * #searchForTurn} holds the tree's lock through it.
     */
    List<SearchHit> search(
            long workspaceId, UUID conversationId, SearchQuery search, Set<ConversationEntry.Surface> surfaces);
}
