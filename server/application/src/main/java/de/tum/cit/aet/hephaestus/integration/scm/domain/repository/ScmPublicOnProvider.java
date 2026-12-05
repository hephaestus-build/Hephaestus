package de.tum.cit.aet.hephaestus.integration.scm.domain.repository;

import de.tum.cit.aet.hephaestus.integration.core.spi.PublicOnProvider;
import de.tum.cit.aet.hephaestus.workspace.spi.RepositoryVisibilityConfirmations;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The stored visibility, by {@link Repository#isPublicOnProvider()}, then the workspace monitor's recent confirmation.
 * The monitor is matched by its repository's name and native id within the workspace.
 */
@Component
@RequiredArgsConstructor
class ScmPublicOnProvider implements PublicOnProvider {
    private final RepositoryRepository repositories;
    private final RepositoryVisibilityConfirmations confirmations;

    @Override
    @Transactional(readOnly = true)
    public Answer publicOnProvider(long workspaceId, long repositoryId) {
        var repository = repositories.findById(repositoryId).orElse(null);
        if (repository == null || !repository.isPublicOnProvider()) return Answer.NOT_PUBLIC;
        return confirmations.confirmedPublic(workspaceId, repository.getNameWithOwner(), repository.getNativeId())
                ? Answer.PUBLIC
                : Answer.UNCONFIRMED;
    }
}
