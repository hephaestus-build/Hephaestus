package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures.granted;
import static de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures.sentToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.GitAccess;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

class GitLabGitCredentialsTest extends BaseUnitTest {
    private static final String SERVER_URL = "https://gitlab.example.test";
    private static final String CLONE_URL = SERVER_URL + "/group/project.git";

    @Mock
    private SourceCredentials credentials;

    @Test
    void shouldSendTheStoredTokenToTheServerOfTheConnection() {
        when(credentials.withToken(1L)).thenReturn(access(new BearerToken("glpat", null)));

        assertThat(sentToken(granted(new GitLabGitCredentials(credentials).find(1L, CLONE_URL))))
                .isEqualTo("glpat");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://gitlab.moved.test/group/project.git", "http://gitlab.example.test/g/p.git", ""})
    void shouldGiveNothingForACloneUrlOnAnotherServer(String cloneUrl) {
        when(credentials.withToken(1L)).thenReturn(access(new BearerToken("glpat", null)));

        assertThat(new GitLabGitCredentials(credentials).find(1L, cloneUrl)).isEqualTo(new GitAccess.None());
    }

    @Test
    void shouldNameTheRefOfAReview() {
        assertThat(new GitLabGitCredentials(credentials).reviewHead(7)).isEqualTo("refs/merge-requests/7/head");
    }

    static Stream<Named<Optional<SourceAccess>>> connectionsWithoutAccess() {
        return Stream.of(
                Named.of("no active connection", Optional.empty()),
                Named.of("no stored token", Optional.of(new SourceAccess(gitLab(5L, 41L, SERVER_URL), null))),
                Named.of("a blank token", access(new BearerToken(" ", null))),
                Named.of(
                        "another provider",
                        Optional.of(new SourceAccess(gitHubToken(5L, SERVER_URL), new BearerToken("personal", null)))));
    }

    @ParameterizedTest
    @MethodSource("connectionsWithoutAccess")
    void shouldGiveNothingWhenTheWorkspaceHasNoAccess(Optional<SourceAccess> access) {
        when(credentials.withToken(1L)).thenReturn(access);

        assertThat(new GitLabGitCredentials(credentials).find(1L, CLONE_URL)).isEqualTo(new GitAccess.None());
    }

    private static Optional<SourceAccess> access(BearerToken token) {
        return Optional.of(new SourceAccess(gitLab(5L, 41L, SERVER_URL), token));
    }
}
