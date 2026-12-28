package de.tum.cit.aet.hephaestus.reviews.groupdetail;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.profile.OwnReviewFilter;
import de.tum.cit.aet.hephaestus.reviews.profile.PracticeProfileReviewService;
import de.tum.cit.aet.hephaestus.reviews.trace.ItemTraceQueryService;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkPageQuery {
    private static final Set<String> WORKSPACE_ACTIVITY = Set.of("scm.pull_request", "scm.issue");

    private final PracticeProfileReviewService reviews;
    private final ItemTraceQueryService traces;
    private final WorkItems items;
    private final RepositoryReadAccess access;
    private final WorkspaceMemberships members;

    WorkPageDTO get(WorkspaceContext workspace, long id, Pageable page) {
        var item = traces.requireItem(workspace.id(), id);
        var own = reviews.list(workspace, new OwnReviewFilter(null, id, null, null, null, false), page);
        if (own.getTotalElements() == 0 && !visibleInWorkspace(workspace.id(), id, item.kind()))
            throw new EntityNotFoundException("Item", Long.toString(id));
        var metadata = items.presentation(workspace.id(), id);
        var listed = OffsetPageDTO.from(own);
        if (metadata == null) return new WorkPageDTO(item, listed, null, null);
        var login = metadata.authorLogin();
        var name = metadata.authorName();
        var author = login == null
                ? null
                : new WorkPageDTO.Author(login, name == null ? login : name, metadata.authorAvatarUrl());
        return new WorkPageDTO(item, listed, metadata.state(), author);
    }

    private boolean visibleInWorkspace(long workspaceId, long id, String kind) {
        if (!WORKSPACE_ACTIVITY.contains(kind)) return false;
        var repositoryItem = items.repositoryItemId(workspaceId, id);
        if (repositoryItem == null) return false;
        return items.items(workspaceId, Set.of(repositoryItem)).stream()
                .filter(repository -> repository.removedAt() == null && repository.sourceId() != null)
                .anyMatch(repository -> !access.confirmedForAll(
                                workspaceId,
                                List.of(repository.sourceId()),
                                () -> members.currentAccountIds(workspaceId))
                        .isEmpty());
    }
}
