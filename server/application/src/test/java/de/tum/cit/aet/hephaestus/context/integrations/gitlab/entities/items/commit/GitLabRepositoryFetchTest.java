package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.GitCredential;
import de.tum.cit.aet.hephaestus.context.connections.integrations.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitLabRepositoryFetchTest extends BaseUnitTest {
    private static final RepositoryKey KEY = new RepositoryKey(7L, 42L);
    private static final String SERVER_URL = "https://gitlab.example.test";
    private static final String CLONE_URL = SERVER_URL + "/group/project.git";

    @Mock
    private ActiveConnections sources;

    @Mock
    private GitCredentials credentials;

    @Mock
    private GitRepositoryManager git;

    private GitLabRepositoryFetch repositoryFetch;

    @BeforeEach
    void setUp() {
        repositoryFetch = new GitLabRepositoryFetch(sources, credentials, git);
    }

    @Test
    void shouldFetchFromTheServerOfTheConnectionAndNameIt() {
        GitCredential credential = GitCredentialFixtures.NOTHING;
        when(sources.findForRequests(7L, 5L)).thenReturn(Optional.of(gitLab(5L, 41L, SERVER_URL)));
        when(credentials.find(7L, 5L, IntegrationKind.GITLAB, CLONE_URL)).thenReturn(Optional.of(credential));

        assertThat(repositoryFetch.fetch(KEY, "group/project", 5L)).isEqualTo(SERVER_URL);

        verify(git).ensureRepository(KEY, CLONE_URL, credential);
    }

    @Test
    void shouldFetchNothingWhenTheConnectionHasNoCredential() {
        when(sources.findForRequests(7L, 5L)).thenReturn(Optional.of(gitLab(5L, 41L, SERVER_URL)));
        when(credentials.find(7L, 5L, IntegrationKind.GITLAB, CLONE_URL)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> repositoryFetch.fetch(KEY, "group/project", 5L))
                .isInstanceOf(IllegalStateException.class);

        verify(git, never()).ensureRepository(any(), any(), any());
    }

    @Test
    void shouldFetchNothingWhenNoGitLabConnectionIsActive() {
        when(sources.findForRequests(7L, 5L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> repositoryFetch.fetch(KEY, "group/project", 5L))
                .isInstanceOf(IllegalStateException.class);

        verify(git, never()).ensureRepository(any(), any(), any());
    }
}
