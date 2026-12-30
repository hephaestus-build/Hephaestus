package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.integrations.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.connections.integrations.GitRefusal;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitFetchFailures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.util.List;
import java.util.Optional;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class ScmRepositoryAccessTest extends BaseUnitTest {
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"OIDC", "SLACK"})
    void shouldRefuseNonScmProvidersBeforeLookingUpAConnection(IdentityProviderType type) {
        var connections = mock(ActiveConnections.class);
        var repositories = mock(RepositoryRepository.class);
        var access = new ScmRepositoryAccess(connections, mock(), repositories, mock(), mock(), mock());
        var repository = new Repository();
        repository.setProviderId(2L);
        var provider = new IdentityProviderLookup.Provider(2L, type, "https://example.test");

        assertThat(catchThrowable(() -> access.authorize(1L, 5L, repository, provider)))
                .asInstanceOf(InstanceOfAssertFactories.type(ItemCaptureException.class))
                .extracting(ItemCaptureException::code)
                .isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE);
        verifyNoInteractions(repositories, connections);
    }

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
        when(repositories.monitors(1L, 5L, 3L)).thenReturn(true);
        when(connections.findActive(1L, 5L)).thenReturn(Optional.of(gitLab(5L, 41L, "https://gitlab.example.com")));
        when(git.isEnabled()).thenReturn(true);
        var access = new ScmRepositoryAccess(
                connections, mock(ScmItemAccess.class), repositories, new GitCredentials(List.of()), git, providers);

        assertThat(access.remote(1L, 5L, repository).cloneUrl())
                .isEqualTo("https://gitlab.example.com/group/project.git");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCallTheSourceNotReadyOnlyDuringASuspensionWhenTheFetchFails(boolean suspended) {
        var connections = mock(ActiveConnections.class);
        when(connections.findActive(1L, 5L))
                .thenReturn(
                        suspended
                                ? Optional.of(gitHubApp(5L, 22L, ConnectionProblemType.PROVIDER_SUSPENDED))
                                : Optional.empty());
        var remote = new ScmRepositoryAccess.Remote(
                new RepositoryKey(1L, 3L), "https://github.com/owner/repo.git", IntegrationKind.GITHUB, 5L);
        var credentials = mock(GitCredentials.class);
        when(credentials.find(1L, 5L, remote.kind(), remote.cloneUrl()))
                .thenReturn(Optional.of(GitCredentialFixtures.NOTHING));
        var git = mock(GitRepositoryManager.class);
        var refused = GitFetchFailures.refused(GitRefusal.Reason.UNKNOWN);
        doThrow(refused).when(git).ensureRepository(remote.key(), remote.cloneUrl(), GitCredentialFixtures.NOTHING);
        var access = new ScmRepositoryAccess(
                connections,
                mock(ScmItemAccess.class),
                mock(RepositoryRepository.class),
                credentials,
                git,
                mock(IdentityProviderLookup.class));

        var failure = catchThrowable(() -> access.sync(remote));

        if (suspended)
            assertThat(failure)
                    .hasCause(refused)
                    .asInstanceOf(InstanceOfAssertFactories.type(ItemCaptureException.class))
                    .extracting(ItemCaptureException::code)
                    .isEqualTo(ItemCaptureCode.SOURCE_NOT_READY);
        else assertThat(failure).isSameAs(refused);
    }
}
