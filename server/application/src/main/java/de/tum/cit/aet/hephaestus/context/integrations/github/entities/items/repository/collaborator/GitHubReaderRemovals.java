package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryAccessRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records that GitHub removed a person's access, so that every monitor of the affected repositories drops the person
 * and a listing that began before the removal cannot name them again. It acts on the ids in the event, not on mirror
 * rows: a listing may have found the person before the mirror stored them.
 */
@Component
@Transactional
@RequiredArgsConstructor
public class GitHubReaderRemovals {

    private final RepositoryAccessRepository readers;
    private final RepositoryRepository repositories;
    private final IdentityProviderLookup providers;
    private final RepositoryObservationStore observations;

    /** GitHub removed the person as a collaborator of one repository. */
    public void removedFromRepository(long serverId, @Nullable Long readerNativeId, @Nullable Long repositoryNativeId) {
        if (readerNativeId != null && repositoryNativeId != null) {
            observations.invalidateReaderListings(serverId, List.of(repositoryNativeId), false);
            readers.forgetReader(serverId, new Long[] {repositoryNativeId}, readerNativeId);
        }
    }

    /**
     * GitHub removed the person from a team or from the organization. The mirror cannot show which repositories a team
     * reaches, also through a parent team, so the person stops counting as a reader of every repository of the
     * organization. That only narrows: the next listing names them again where they still read.
     */
    public void removedFromOrganization(
            long serverId, @Nullable Long readerNativeId, @Nullable String organizationLogin) {
        if (readerNativeId != null && organizationLogin != null) {
            List<Long> repositoriesInOrganization =
                    repositories.findNativeIdsByOrganizationLogin(organizationLogin, serverId);
            observations.invalidateReaderListings(serverId, repositoriesInOrganization, true);
            if (!repositoriesInOrganization.isEmpty())
                readers.forgetReader(serverId, repositoriesInOrganization.toArray(Long[]::new), readerNativeId);
        }
    }

    /**
     * GitHub removed a team's access to one repository. The mirror cannot show which members the team gave their only
     * access, so the repository's listing stops proving its readers until the next one.
     */
    public void teamAccessRemoved(@Nullable Long repositoryNativeId) {
        if (repositoryNativeId != null) {
            providers.findId(IdentityProviderType.GITHUB, "https://github.com").ifPresent(serverId -> {
                observations.invalidateReaderListings(serverId, List.of(repositoryNativeId), true);
                readers.endListings(serverId, repositoryNativeId);
            });
        }
    }
}
