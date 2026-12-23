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
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.connections.provider.GitRefusal;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitLabGitCredentialsTest extends BaseUnitTest {
    private static final String SERVER_URL = "https://gitlab.example.test";
    private static final String CLONE_URL = SERVER_URL + "/group/project.git";

    @Mock
    private SourceCredentials credentials;

    private final List<String> reads = new ArrayList<>();
    private HttpStatus apiAnswer = HttpStatus.OK;

    @Test
    void shouldSendTheStoredTokenToTheServerOfTheConnection() {
        when(credentials.withToken(1L)).thenReturn(access(new BearerToken("glpat", null)));

        assertThat(sentToken(granted(source().find(1L, CLONE_URL)))).isEqualTo("glpat");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://gitlab.moved.test/group/project.git", "http://gitlab.example.test/g/p.git", ""})
    void shouldGiveNothingForACloneUrlOnAnotherServer(String cloneUrl) {
        when(credentials.withToken(1L)).thenReturn(access(new BearerToken("glpat", null)));

        assertThat(source().find(1L, cloneUrl)).isEqualTo(new GitAccess.None());
    }

    @Test
    void shouldNameTheRefOfAReview() {
        assertThat(source().reviewHead(7)).isEqualTo("refs/merge-requests/7/head");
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

        assertThat(source().find(1L, CLONE_URL)).isEqualTo(new GitAccess.None());
    }

    static Stream<Arguments> answersOfTheApi() {
        return Stream.of(
                Arguments.of(HttpStatus.OK, GitRefusal.Reason.GIT_PERMISSION),
                Arguments.of(HttpStatus.UNAUTHORIZED, GitRefusal.Reason.CREDENTIAL),
                Arguments.of(HttpStatus.FORBIDDEN, GitRefusal.Reason.REPOSITORY),
                Arguments.of(HttpStatus.NOT_FOUND, GitRefusal.Reason.REPOSITORY),
                Arguments.of(HttpStatus.TOO_MANY_REQUESTS, GitRefusal.Reason.UNKNOWN));
    }

    @ParameterizedTest
    @MethodSource("answersOfTheApi")
    void shouldAskTheApiForTheProjectAfterGitWasRefused(HttpStatus answer, GitRefusal.Reason reason) {
        when(credentials.withToken(1L)).thenReturn(access(new BearerToken("glpat", null)));
        var credential = granted(source().find(1L, SERVER_URL + "/group/sub/a%20project.git"));
        apiAnswer = answer;

        assertThat(credential.afterRefusal()).isEqualTo(reason);

        assertThat(reads).containsExactly(SERVER_URL + "/api/v4/projects/group%2Fsub%2Fa%20project Bearer glpat");
    }

    @Test
    void shouldNotBlameATokenThatWasReplacedDuringTheFetch() {
        when(credentials.withToken(1L)).thenReturn(access(new BearerToken("old", null)));
        var credential = granted(source().find(1L, CLONE_URL));
        when(credentials.withToken(1L)).thenReturn(access(new BearerToken("new", null)));

        assertThat(credential.afterRefusal())
                .isInstanceOfSatisfying(
                        GitRefusal.Renewed.class,
                        renewed -> assertThat(GitCredentialFixtures.sentToken(renewed.credential()))
                                .isEqualTo("new"));
        assertThat(reads).allMatch(read -> read.endsWith("Bearer new"));
    }

    private GitLabGitCredentials source() {
        return new GitLabGitCredentials(
                credentials,
                GitLabCallsFixture.answeredBy(
                        credentials,
                        request -> Mono.fromSupplier(() -> {
                            reads.add(request.url() + " " + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                            return ClientResponse.create(apiAnswer).build();
                        })));
    }

    private static Optional<SourceAccess> access(BearerToken token) {
        return Optional.of(new SourceAccess(gitLab(5L, 41L, SERVER_URL), token));
    }
}
