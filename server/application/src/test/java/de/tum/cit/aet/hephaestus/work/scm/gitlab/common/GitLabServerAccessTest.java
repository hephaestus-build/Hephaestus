package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.ReplacedGitLabConnection.pair;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebClients;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.commit.GitLabCommitSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuedependency.GitLabIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabApprovalClient;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.repository.collaborator.GitLabProjectUsersClient;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission.ProjectRead;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabScmTokenSource;
import java.util.Collections;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** Each request to GitLab uses the server and the token of one read of the workspace's connection. */
class GitLabServerAccessTest extends BaseUnitTest {

    private static final long WORKSPACE = 1L;
    private static final long PROJECT = 7L;

    private final ReplacedGitLabConnection connection = new ReplacedGitLabConnection(WORKSPACE);

    @Test
    void shouldReadEveryPageOfCommitsWithOneConnection() {
        var full = Collections.nCopies(100, "{\"id\":\"%s\"}".formatted("a".repeat(40)));

        commits(
                        connection.tokens(),
                        answering(
                                request -> json(request.url().getQuery().contains("&page=1") ? full.toString() : "[]")))
                .syncCommitsForRepository(WORKSPACE, repository(), null, mock(ProjectRead.class));

        assertThat(connection.requests()).containsExactly(pair(1), pair(1));
    }

    @Test
    void shouldReadEveryPageOfProjectUsersWithOneConnection() throws InterruptedException {
        var users = users(
                connection.tokens(),
                answering(request -> request.url().getQuery().endsWith("page=1")
                        ? json("[{\"id\":1}]", "2")
                        : json("[{\"id\":2}]", "")));

        assertThat(users.list(WORKSPACE, PROJECT)).containsExactlyInAnyOrder(1L, 2L);
        assertThat(connection.requests()).containsExactly(pair(1), pair(1));
    }

    @Test
    void shouldReadTheLinksOfEveryIssueWithOneConnection() {
        dependencies(connection.tokens(), answering(request -> json("[]")))
                .syncDependenciesForRepository(WORKSPACE, repository(), mock(ProjectRead.class));

        assertThat(connection.requests()).containsExactly(pair(1), pair(1));
    }

    @Test
    void shouldReadOnlyTheNewConnectionAfterAReplacement() {
        var closing = new GitLabClosingIssueClient(connection.tokens(), answering(request -> json("[]")));
        var approvals = new GitLabApprovalClient(connection.tokens(), answering(request -> json("{}")));

        assertThat(closing.closesIssues(WORKSPACE, PROJECT, 3)).isEmpty();
        assertThat(approvals.read(WORKSPACE, PROJECT, 3)).isNotNull();

        assertThat(connection.requests()).containsExactly(pair(1), pair(2));
    }

    @ParameterizedTest(name = "active GitHub connection: {0}")
    @ValueSource(booleans = {false, true})
    void shouldSendNothingWithoutAnActiveGitLabConnection(boolean gitHub) {
        var credentials = mock(SourceCredentials.class);
        when(credentials.withToken(WORKSPACE))
                .thenReturn(
                        gitHub
                                ? Optional.of(new SourceAccess(
                                        gitHubToken(5L, "https://github.com"), new BearerToken("ghp-test-token", null)))
                                : Optional.empty());
        var tokens = new GitLabTokenService(credentials);
        var clients = answering(request -> json("[]"));
        var read = mock(ProjectRead.class);

        assertThat(new GitLabClosingIssueClient(tokens, clients).closesIssues(WORKSPACE, PROJECT, 3))
                .isNull();
        assertThat(new GitLabApprovalClient(tokens, clients).read(WORKSPACE, PROJECT, 3))
                .isNull();
        var users = users(tokens, clients);
        assertThatThrownBy(() -> users.list(WORKSPACE, PROJECT)).isInstanceOf(IllegalStateException.class);
        var commits = commits(tokens, clients);
        assertThatThrownBy(() -> commits.syncCommitsForRepository(WORKSPACE, repository(), null, read))
                .isInstanceOf(IllegalStateException.class);
        var dependencies = dependencies(tokens, clients);
        assertThatThrownBy(() -> dependencies.syncDependenciesForRepository(WORKSPACE, repository(), read))
                .isInstanceOf(IllegalStateException.class);

        assertThat(connection.requests()).isEmpty();
    }

    @Test
    void shouldNameOnlyTheServerOfTheActiveGitLabConnection() {
        var sources = mock(
                SourceConnections.class,
                withSettings().defaultAnswer(CALLS_REAL_METHODS).strictness(Strictness.LENIENT));
        var source = new GitLabScmTokenSource(sources, connection.tokens());

        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(gitLab(5L, 41L, "https://gitlab.example.test/")));
        assertThat(source.serverUrl(WORKSPACE)).contains("https://gitlab.example.test");

        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(gitHubToken(5L, "https://github.com")));
        assertThat(source.serverUrl(WORKSPACE)).isEmpty();

        when(sources.findActive(WORKSPACE)).thenReturn(Optional.empty());
        assertThat(source.serverUrl(WORKSPACE)).isEmpty();
    }

    private GitLabWebClients answering(Function<ClientRequest, ClientResponse> answer) {
        return () ->
                connection.recorded(WebClient.builder().exchangeFunction(request -> Mono.just(answer.apply(request))));
    }

    private static GitLabCommitSyncService commits(GitLabTokenService tokens, GitLabWebClients clients) {
        var admission = mock(GitLabProjectAdmission.class);
        lenient().when(admission.runWrite(any(), any())).thenReturn(true);
        return new GitLabCommitSyncService(
                mock(CommitRepository.class),
                mock(CommitContributorRepository.class),
                mock(CommitAuthorResolver.class),
                tokens,
                event -> {},
                clients,
                admission);
    }

    private static GitLabProjectUsersClient users(GitLabTokenService tokens, GitLabWebClients clients) {
        return new GitLabProjectUsersClient(tokens, mock(GitLabGraphQlClientProvider.class), clients);
    }

    private static GitLabIssueDependencySyncService dependencies(GitLabTokenService tokens, GitLabWebClients clients) {
        var issues = mock(IssueRepository.class);
        when(issues.findAllIssuesByRepositoryId(anyLong()))
                .thenReturn(IntStream.of(1, 2)
                        .mapToObj(number -> {
                            var issue = new Issue();
                            issue.setId(1000L + number);
                            issue.setNumber(number);
                            return issue;
                        })
                        .toList());
        return new GitLabIssueDependencySyncService(
                issues,
                mock(RepositoryRepository.class),
                tokens,
                mock(GitLabRateLimitTracker.class),
                clients,
                mock(GitLabProjectAdmission.class));
    }

    private static Repository repository() {
        var repository = new Repository();
        repository.setId(11L);
        repository.setNameWithOwner("group/project");
        repository.setDefaultBranch("main");
        repository.setNativeId(PROJECT);
        repository.setProviderId(2L);
        return repository;
    }

    private static ClientResponse json(String body) {
        return json(body, "");
    }

    private static ClientResponse json(String body, String nextPage) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header("X-Next-Page", nextPage)
                .body(body)
                .build();
    }
}
