package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

/** Check the authority of an external client again when the tool is ready to return a call. */
@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
@RequiredArgsConstructor
class ReviewCallAccess {
    private final ReviewSummaryQueryService reviews;
    private final McpWriteAccess access;
    private final WorkReadAccess work;

    void require(WorkspaceContext workspace, UUID id, long account) {
        if (!permits(workspace, id, account, true)) throw new EntityNotFoundException("Review work", "unavailable");
    }

    boolean permits(WorkspaceContext workspace, UUID id, long account) {
        return permits(workspace, id, account, false);
    }

    private boolean permits(WorkspaceContext workspace, UUID id, long account, boolean required) {
        var review = reviews.require(workspace.id(), id);
        if (review.getOrigin() != ReviewOrigin.TRIAL)
            return work.readable(workspace.id(), Set.of(review.getItemId()), account)
                    .contains(review.getItemId());
        if (!required) return access.permitsCurrentAdmin(workspace.id(), workspace.slug(), account);
        access.requireCurrentAdmin(workspace.id(), workspace.slug(), account);
        return true;
    }
}
