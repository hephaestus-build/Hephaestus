package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.Boards;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewedBoards;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewedBoardsAdapter implements ReviewedBoards {
    private final Boards boards;
    private final SubmittedVersions versions;

    @Override
    public boolean hold(long workspaceId, long boardId) {
        return boards.hold(workspaceId, boardId);
    }

    @Override
    public boolean tryHold(long workspaceId, long boardId) {
        return boards.tryHold(workspaceId, boardId);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> endedVersions(long workspaceId, long boardId, Collection<UUID> versionIds) {
        var refs = versionIds.stream()
                .distinct()
                .map(id -> new SubmittedVersions.Ref(boardId, id))
                .toList();
        var states = versions.states(workspaceId, refs);
        return refs.stream()
                .filter(ref -> states.get(ref) != SubmittedVersions.State.AVAILABLE)
                .map(SubmittedVersions.Ref::versionId)
                .collect(Collectors.toUnmodifiableSet());
    }
}
