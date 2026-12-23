package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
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
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/** Reads that belong together stay on the connection that they began with, and its token goes only to its server. */
class GitLabServerAccessTest extends BaseUnitTest {

    private static final long WORKSPACE = 1L;
    private static final long PROJECT = 7L;

    private final SourceCredentials credentials = mock(SourceCredentials.class);

    /** The server and the authorization of each request that reached GitLab, in order. */
    private final List<String> requests = new ArrayList<>();

    @Test
    void shouldReadNoFurtherPageOfCommitsAfterAReplacement() {
        var full = Collections.nCopies(100, "{\"id\":\"%s\"}".formatted("a".repeat(40)));
        connect(1);

        var result = commits(replacedAfterEachAnswer(json(full.toString())))
                .syncCommitsForRepository(WORKSPACE, repository(), null, mock(ProjectRead.class));

        assertThat(result).isEqualTo(SyncResult.abortedError(100));
        assertThat(requests).containsExactly(pair(1));
    }

    @Test
    void shouldReadNoFurtherPageOfProjectUsersAfterAReplacement() {
        connect(1);
        var users = users(replacedAfterEachAnswer(json("[{\"id\":1}]", "2")));

        assertThatThrownBy(() -> users.list(WORKSPACE, PROJECT)).isInstanceOf(ConnectionEndedException.class);

        assertThat(requests).containsExactly(pair(1));
    }

    @Test
    void shouldReadTheLinksOfNoFurtherIssueAfterAReplacement() {
        connect(1);

        var result = dependencies(replacedAfterEachAnswer(json("[]")))
                .syncDependenciesForRepository(WORKSPACE, repository(), mock(ProjectRead.class));

        assertThat(result).isEqualTo(SyncResult.abortedError(0));
        assertThat(requests).containsExactly(pair(1));
    }

    @Test
    void shouldReadOnlyTheNewConnectionAfterAReplacement() {
        connect(1);
        var closing = new GitLabClosingIssueClient(replacedAfterEachAnswer(json("[]")));
        var approvals = new GitLabApprovalClient(replacedAfterEachAnswer(json("{}")));

        assertThat(closing.closesIssues(WORKSPACE, PROJECT, 3)).isEmpty();
        assertThat(approvals.read(WORKSPACE, PROJECT, 3)).isNotNull();

        assertThat(requests).containsExactly(pair(1), pair(2));
    }

    @ParameterizedTest(name = "active GitHub connection: {0}")
    @ValueSource(booleans = {false, true})
    void shouldSendNothingWithoutAnActiveGitLabConnection(boolean gitHub) {
        when(credentials.withToken(WORKSPACE))
                .thenReturn(
                        gitHub
                                ? Optional.of(new SourceAccess(
                                        gitHubToken(5L, "https://github.com"), new BearerToken("ghp-test-token", null)))
                                : Optional.empty());
        var gitlab = replacedAfterEachAnswer(json("[]"));
        var read = mock(ProjectRead.class);

        assertThat(new GitLabClosingIssueClient(gitlab).closesIssues(WORKSPACE, PROJECT, 3))
                .isNull();
        assertThat(new GitLabApprovalClient(gitlab).read(WORKSPACE, PROJECT, 3)).isNull();
        var users = users(gitlab);
        assertThatThrownBy(() -> users.list(WORKSPACE, PROJECT)).isInstanceOf(IllegalStateException.class);
        var commits = commits(gitlab);
        assertThatThrownBy(() -> commits.syncCommitsForRepository(WORKSPACE, repository(), null, read))
                .isInstanceOf(IllegalStateException.class);
        var dependencies = dependencies(gitlab);
        assertThatThrownBy(() -> dependencies.syncDependenciesForRepository(WORKSPACE, repository(), read))
                .isInstanceOf(IllegalStateException.class);

        assertThat(requests).isEmpty();
    }

    @Test
    void shouldNameOnlyTheServerOfTheActiveGitLabConnection() {
        var sources = mock(
                SourceConnections.class,
                withSettings().defaultAnswer(CALLS_REAL_METHODS).strictness(Strictness.LENIENT));
        var source = new GitLabScmTokenSource(sources, new GitLabTokenService(credentials));

        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(gitLab(5L, 41L, "https://gitlab.example.test/")));
        assertThat(source.serverUrl(WORKSPACE)).contains("https://gitlab.example.test");

        when(sources.findActive(WORKSPACE)).thenReturn(Optional.of(gitHubToken(5L, "https://github.com")));
        assertThat(source.serverUrl(WORKSPACE)).isEmpty();

        when(sources.findActive(WORKSPACE)).thenReturn(Optional.empty());
        assertThat(source.serverUrl(WORKSPACE)).isEmpty();
    }

    /** The workspace gets a connection to another server after each answer. */
    private GitLabCalls replacedAfterEachAnswer(ClientResponse answer) {
        return GitLabCallsFixture.answeredBy(
                credentials,
                request -> Mono.fromSupplier(() -> {
                    requests.add("https://" + request.url().getHost() + " "
                            + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
                    connect(requests.size() + 1);
                    return answer.mutate().build();
                }));
    }

    private void connect(int number) {
        when(credentials.withToken(WORKSPACE))
                .thenReturn(Optional.of(new SourceAccess(
                        gitLab(number, 41L, "https://gitlab-" + number + ".example.test"),
                        new BearerToken("token-" + number, null))));
    }

    private static String pair(int number) {
        return "https://gitlab-" + number + ".example.test Bearer token-" + number;
    }

    private static GitLabCommitSyncService commits(GitLabCalls gitlab) {
        var admission = mock(GitLabProjectAdmission.class);
        lenient().when(admission.runWrite(any(), any())).thenReturn(true);
        lenient().when(admission.renewed(any(ProjectRead.class))).thenAnswer(call -> call.getArgument(0));
        lenient().when(admission.current(any())).thenReturn(true);
        return new GitLabCommitSyncService(
                mock(CommitRepository.class),
                mock(CommitContributorRepository.class),
                mock(CommitAuthorResolver.class),
                gitlab,
                event -> {},
                admission);
    }

    private static GitLabProjectUsersClient users(GitLabCalls gitlab) {
        return new GitLabProjectUsersClient(gitlab, mock(GitLabGraphQlClientProvider.class));
    }

    private static GitLabIssueDependencySyncService dependencies(GitLabCalls gitlab) {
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
        var admission = mock(GitLabProjectAdmission.class);
        // The project is still in the workspace, so the result tells how the run ended.
        lenient().when(admission.current(any())).thenReturn(true);
        return new GitLabIssueDependencySyncService(issues, mock(RepositoryRepository.class), gitlab, admission);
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
