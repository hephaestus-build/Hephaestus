package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.work.spi.ToolRootErasure;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes groups with their members. A disconnect and a purge need it also after an operator turned GitLab off, so it
 * depends on no setting, unlike {@link Groups}.
 */
@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class GitLabRootErasure implements ToolRootErasure {
    private final GroupRepository groups;
    private final GroupMemberRepository members;
    private final WorkspaceGroupRepository links;
    private final OwnerScope owners;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Step begin(
            long workspaceId,
            @Nullable Long connectionId,
            Collection<Long> releasedRoots,
            Collection<Long> repositoryIds) {
        // Before the erasure removes the projects: another one can wait here while it holds the projects that it
        // removed.
        if (!releasedRoots.isEmpty()) groups.lockForRemoval();
        Long[] roots = releasedRoots.toArray(Long[]::new);
        return remaining -> {
            int deleted = delete(groups.findUnheldFrom(roots));
            owners.ofWorkspaceJob(workspaceId);
            links.deleteUnreachedSettings(workspaceId);
            return deleted;
        };
    }

    /** The members go first: the database ends what they had through a group while its projects still name it. */
    int delete(List<Long> ids) {
        if (ids.isEmpty()) return 0;
        Long[] gone = ids.toArray(Long[]::new);
        members.deleteAllOf(gone);
        groups.releaseProjects(gone);
        groups.releaseSubgroups(gone);
        return groups.deleteReleased(gone);
    }
}
