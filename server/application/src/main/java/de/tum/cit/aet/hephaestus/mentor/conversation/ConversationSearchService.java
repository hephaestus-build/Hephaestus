package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.SurfaceRemovals;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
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
        List<SearchHit> hits = search(
                workspaceId, turn.getConversationId(), search, turn.getSurface().readable());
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
        return entries
                .searchByWorkspaceId(
                        workspaceId,
                        scoped,
                        surfaces.stream().map(Enum::name).toList(),
                        search,
                        removals.removedAt(workspaceId).orElse(null))
                .stream()
                .limit(Math.clamp(search.limit(), 1, MAX_SEARCH_HITS))
                .map(hit -> new SearchHit(
                        hit.getId(),
                        hit.getConversationId(),
                        hit.getCreatedAt(),
                        ConversationEntry.Surface.valueOf(hit.getSurface()),
                        ConversationEntry.Kind.valueOf(hit.getKind()),
                        hit.getExcerpt()))
                .toList();
    }
}
