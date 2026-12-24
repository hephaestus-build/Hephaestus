package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.SurfaceRemovals;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class ConversationSearchService implements ConversationSearch {
    private final ConversationRepository conversations;
    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final ConversationBasis basis;
    private final SurfaceRemovals removals;

    @Override
    @Transactional
    public List<SearchHit> searchForTurn(long workspaceId, UUID turnId, SearchQuery search) {
        ConversationTurn turn = turns.findByIdAndWorkspaceId(turnId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("ConversationTurn", turnId.toString()));
        UUID attemptBasis = turn.getBasisId();
        Conversation conversation = conversations
                .findByIdAndWorkspaceId(turn.getConversationId(), workspaceId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Conversation", turn.getConversationId().toString()));
        conversations.shareByIdAndWorkspaceId(conversation.rootId(), workspaceId);
        // The question often holds the words that the model searches for, so it would be the best match.
        UUID question = entries.findStimulus(workspaceId, turnId).getId();
        List<SearchHit> hits = searchWithout(
                question,
                workspaceId,
                turn.getConversationId(),
                search,
                turn.getSurface().readable());
        if (attemptBasis != null) {
            basis.bind(
                    workspaceId,
                    attemptBasis,
                    hits.stream().map(SearchHit::entryId).toList());
        }
        return hits;
    }

    @Override
    public List<SearchHit> search(
            long workspaceId, UUID conversationId, SearchQuery search, Set<ConversationEntry.Surface> surfaces) {
        return searchWithout(null, workspaceId, conversationId, search, surfaces);
    }

    private List<SearchHit> searchWithout(
            @Nullable UUID question,
            long workspaceId,
            UUID conversationId,
            SearchQuery search,
            Set<ConversationEntry.Surface> surfaces) {
        Conversation conversation = conversations
                .findByIdAndWorkspaceId(conversationId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Conversation", conversationId.toString()));
        List<UUID> scoped = new ArrayList<>();
        switch (search.scope()) {
            case MAIN -> scoped.add(conversation.rootId());
            case THIS -> scoped.add(conversation.getId());
            case ALL -> {
                scoped.add(conversation.rootId());
                conversations.findByWorkspaceIdAndParentConversationId(workspaceId, conversation.rootId()).stream()
                        .map(Conversation::getId)
                        .forEach(scoped::add);
            }
        }
        List<String> readable = surfaces.stream().map(Enum::name).toList();
        Instant removedAt = removals.removedAt(workspaceId).orElse(null);
        SearchQuery asked = search.anyWord();
        int limit = Math.clamp(search.limit(), 1, MAX_SEARCH_HITS);
        List<SearchHit> found = entries.searchByWorkspaceId(workspaceId, scoped, readable, asked, removedAt).stream()
                .filter(hit -> !hit.getId().equals(question))
                .limit(limit)
                .map(ConversationSearchService::hit)
                .toList();
        if (asked.query() == null || found.isEmpty()) {
            return found;
        }
        Map<UUID, List<SearchHit>> near = new HashMap<>();
        for (ConversationEntryRepository.MessageNearHit message : entries.findNearHits(
                workspaceId,
                found.stream().map(SearchHit::entryId).toList(),
                readable,
                asked,
                MESSAGES_AROUND_HIT,
                removedAt)) {
            if (!message.getId().equals(question)) {
                near.computeIfAbsent(message.getHitId(), _ -> new ArrayList<>()).add(hit(message));
            }
        }
        return withTheirTalk(found, near, limit);
    }

    /** Each hit with the messages near it, oldest first. A hit comes alone when they do not fit in what is left of the limit. */
    private static List<SearchHit> withTheirTalk(List<SearchHit> found, Map<UUID, List<SearchHit>> near, int limit) {
        Map<UUID, SearchHit> matches = found.stream().collect(Collectors.toMap(SearchHit::entryId, hit -> hit));
        Map<UUID, SearchHit> shown = new LinkedHashMap<>();
        for (SearchHit match : found) {
            if (shown.containsKey(match.entryId())) {
                continue;
            }
            List<SearchHit> talk = near.getOrDefault(match.entryId(), List.of(match)).stream()
                    .filter(message -> !shown.containsKey(message.entryId()))
                    .toList();
            List<SearchHit> fitting = shown.size() + talk.size() <= limit ? talk : List.of(match);
            for (SearchHit message : fitting) {
                if (shown.size() < limit) {
                    shown.putIfAbsent(message.entryId(), matches.getOrDefault(message.entryId(), message));
                }
            }
        }
        return List.copyOf(shown.values());
    }

    private static SearchHit hit(ConversationEntryRepository.SearchHit row) {
        return new SearchHit(
                row.getId(),
                row.getConversationId(),
                row.getCreatedAt(),
                ConversationEntry.Surface.valueOf(row.getSurface()),
                ConversationEntry.Kind.valueOf(row.getKind()),
                row.getExcerpt());
    }
}
