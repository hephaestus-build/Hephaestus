package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedBoards;
import de.tum.cit.aet.hephaestus.work.spi.Boards;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewedBoardsAdapter implements ReviewedBoards {
    private final Boards boards;

    @Override
    public boolean hold(long workspaceId, long boardId) {
        return boards.hold(workspaceId, boardId);
    }

    @Override
    public boolean tryHold(long workspaceId, long boardId) {
        return boards.tryHold(workspaceId, boardId);
    }
}
