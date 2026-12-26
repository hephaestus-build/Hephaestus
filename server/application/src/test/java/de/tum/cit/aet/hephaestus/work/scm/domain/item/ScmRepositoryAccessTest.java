package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ScmRepositoryAccessTest extends BaseUnitTest {
    @Test
    void shouldCloneFromTheServerThatTheConnectionNames() {
        var connections = mock(ActiveConnections.class);
        var repositories = mock(RepositoryRepository.class);
        var git = mock(GitRepositoryManager.class);
        var providers = mock(IdentityProviderLookup.class);
        var repository = new Repository();
        repository.setId(3L);
        repository.setProviderId(2L);
        repository.setNameWithOwner("group/project");
        when(providers.findById(anyLong()))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        2L, IdentityProviderType.GITLAB, "https://GitLab.example.com:443")));
        when(repositories.isMonitored(1L, 3L)).thenReturn(true);
        when(connections.findActive(1L, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(gitLab(5L, 41L, "https://gitlab.example.com")));
        when(git.isEnabled()).thenReturn(true);
        var access = new ScmRepositoryAccess(
                connections, mock(ScmItemAccess.class), repositories, new GitCredentials(List.of()), git, providers);

        assertThat(access.remote(1L, repository).cloneUrl()).isEqualTo("https://gitlab.example.com/group/project.git");
    }
}
