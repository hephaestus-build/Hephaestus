package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.context.integrations.git.access.GitCredentialFixtures.granted;
import static de.tum.cit.aet.hephaestus.context.integrations.git.access.GitCredentialFixtures.sentToken;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.git.access.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitAccess;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitRefusal;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitLabGitCredentialsTest extends BaseUnitTest {
    private static final String SERVER_URL = "https://gitlab.example.test";
    private static final String CLONE_URL = SERVER_URL + "/group/project.git";

    private final ConnectedWorkspaces credentials = new ConnectedWorkspaces();

    private final List<String> reads = new ArrayList<>();
    private HttpStatus apiAnswer = HttpStatus.OK;

    @Test
    void shouldSendTheStoredTokenToTheServerOfTheConnection() {
        credentials.connect(1L, gitLab(5L, 41L, SERVER_URL), "glpat");

        assertThat(sentToken(granted(source().find(1L, 5L, CLONE_URL)))).isEqualTo("glpat");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://gitlab.moved.test/group/project.git",
                "http://gitlab.example.test/g/p.git",
                "https://gitlab.example.test/g/../p.git",
                ""
            })
    void shouldGiveNothingForAnInvalidPathOrAnotherServer(String cloneUrl) {
        credentials.connect(1L, gitLab(5L, 41L, SERVER_URL), "glpat");

        assertThat(source().find(1L, 5L, cloneUrl)).isEqualTo(new GitAccess.None());
    }

    @Test
    void shouldNeverRetryWithAnotherConnectionAtTheSameServer() {
        credentials.connect(1L, gitLab(5L, 41L, SERVER_URL), "original");
        var credential = granted(source().findForSync(1L, 5L, CLONE_URL));
        credentials.connect(1L, gitLab(6L, 42L, SERVER_URL), "peer");

        assertThat(credential.afterRefusal()).isEqualTo(GitRefusal.Reason.UNKNOWN);
        assertThat(source().find(1L, 5L, CLONE_URL)).isEqualTo(new GitAccess.None());
        assertThat(reads).isEmpty();
    }

    @Test
    void shouldNameTheRefOfAReview() {
        assertThat(source().reviewHead(7)).isEqualTo("refs/merge-requests/7/head");
    }

    static Stream<Named<Optional<Row>>> connectionsWithoutAccess() {
        return Stream.of(
                Named.of("no active connection", Optional.empty()),
                Named.of("no stored token", Optional.of(new Row(gitLab(5L, 41L, SERVER_URL), null))),
                Named.of(
                        "a blank token", Optional.of(new Row(gitLab(5L, 41L, SERVER_URL), new BearerToken(" ", null)))),
                Named.of(
                        "another provider",
                        Optional.of(new Row(gitHubToken(5L, SERVER_URL), new BearerToken("personal", null)))));
    }

    @ParameterizedTest
    @MethodSource("connectionsWithoutAccess")
    void shouldGiveNothingWhenTheWorkspaceHasNoAccess(Optional<Row> access) {
        access.ifPresent(row -> credentials.connect(1L, row));

        assertThat(source().find(1L, 5L, CLONE_URL)).isEqualTo(new GitAccess.None());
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
        credentials.connect(1L, gitLab(5L, 41L, SERVER_URL), "glpat");
        var credential = granted(source().find(1L, 5L, SERVER_URL + "/group/sub/a%20project.git"));
        apiAnswer = answer;

        assertThat(credential.afterRefusal()).isEqualTo(reason);

        assertThat(reads).containsExactly(SERVER_URL + "/api/v4/projects/group%2Fsub%2Fa%20project Bearer glpat");
    }

    @Test
    void shouldNotBlameATokenThatWasReplacedDuringTheFetch() {
        credentials.connect(1L, gitLab(5L, 41L, SERVER_URL), "old");
        var credential = granted(source().find(1L, 5L, CLONE_URL));
        credentials.connect(1L, gitLab(5L, 41L, SERVER_URL), "new");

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
}
