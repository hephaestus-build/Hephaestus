package de.tum.cit.aet.hephaestus.integration.scm.domain.repository;

import de.tum.cit.aet.hephaestus.integration.core.spi.StoredRepositoryVisibility;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The stored visibility by {@link Repository#isPublicOnProvider()}, the one home of that flag's rule. */
@Component
@RequiredArgsConstructor
class ScmStoredRepositoryVisibility implements StoredRepositoryVisibility {
    private final RepositoryRepository repositories;

    @Override
    @Transactional(readOnly = true)
    public Optional<Stored> stored(long repositoryId) {
        return repositories
                .findById(repositoryId)
                .map(repository -> new Stored(
                        repository.isPublicOnProvider(), repository.getNameWithOwner(), repository.getNativeId()));
    }
}
