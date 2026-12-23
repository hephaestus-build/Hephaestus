package de.tum.cit.aet.hephaestus.work.scm.domain.workdir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.GitAccess;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialSource;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.RepositoryFetchException;
import java.net.SocketTimeoutException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitCredentialsTest extends BaseUnitTest {
    private static final String CLONE_URL = "https://github.com/owner/repo.git";

    @Mock
    private GitCredentialSource github;

    private GitCredentials credentials;

    @BeforeEach
    void setUp() {
        lenient().when(github.kind()).thenReturn(IntegrationKind.GITHUB);
        lenient().when(github.reviewHead(anyLong())).thenReturn("refs/pull/7/head");
        credentials = new GitCredentials(List.of(github));
    }

    @Test
    void shouldAskOnlyTheProviderOfTheRepository() {
        var credential = GitCredentialFixtures.signIn("token");
        when(github.find(1L, CLONE_URL)).thenReturn(new GitAccess.Granted(credential));

        assertThat(credentials.find(1L, IntegrationKind.GITHUB, CLONE_URL)).contains(credential);
        assertThat(credentials.find(1L, IntegrationKind.GITLAB, CLONE_URL)).isEmpty();
        assertThat(credentials.reviewHead(IntegrationKind.GITHUB, 7)).contains("refs/pull/7/head");
        assertThat(credentials.reviewHead(IntegrationKind.GITLAB, 7)).isEmpty();
    }

    /** An empty answer would say that the workspace has no access. */
    @Test
    void shouldFailAsAFetchThatCanBeTriedAgainWhenTheProviderGivesNoTokenNow() {
        when(github.find(1L, CLONE_URL))
                .thenReturn(new GitAccess.Unavailable(new IllegalStateException(new SocketTimeoutException())));

        assertThatThrownBy(() -> credentials.find(1L, IntegrationKind.GITHUB, CLONE_URL))
                .isInstanceOf(RepositoryFetchException.class)
                .satisfies(failure ->
                        assertThat(TransientFailures.isTransient(failure)).isTrue());
    }

    @Test
    void shouldGiveNothingWhenTheWorkspaceHasNoAccess() {
        when(github.find(1L, CLONE_URL)).thenReturn(new GitAccess.None());

        assertThat(credentials.find(1L, IntegrationKind.GITHUB, CLONE_URL)).isEmpty();
    }

    @Test
    void shouldNameNoReviewRefForWorkWithoutAReviewNumber() {
        assertThat(credentials.reviewHead(IntegrationKind.GITHUB, 0)).isEmpty();
    }
}
