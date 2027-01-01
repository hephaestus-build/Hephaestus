package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issuedependency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabIssueDependencySyncServiceTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final long SCOPE_ID = 1L;
    private static final long REPO_ID = 500L;

    @Mock
    private GitLabIssueRepository issueRepository;

    @Mock
    private ProjectRepository repositoryRepository;

    @Mock
    private GitLabCalls gitlab;

    private GitLabIssueDependencySyncService service;

    private final Project repository = repositoryWithNativeId();

    @BeforeEach
    void setUp() {
        service = new GitLabIssueDependencySyncService(
                issueRepository, repositoryRepository, gitlab, mock(ScmWorkItemIndex.class), projectAdmission);
    }

    private static Project repositoryWithNativeId() {
        Project repository = project();
        repository.setNativeId(4242L);
        return repository;
    }

    @Test
    void shouldSkipLinksWhenProjectHasNoIssues() {
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);

        when(issueRepository.findLive(REPO_ID)).thenReturn(List.of());

        SyncResult result = service.syncDependenciesForRepository(SCOPE_ID, repository);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        assertThat(result.count()).isZero();
        verifyNoInteractions(gitlab);
    }

    @Test
    void shouldReadEveryIssueWhenAProjectHasMoreIssuesThanOneRunUsedToRead() {
        List<GitLabIssue> issues = issues(250);
        AtomicInteger reads = new AtomicInteger();
        GitLabIssueDependencySyncService reading = serviceAnswering(issues, request -> {
            reads.incrementAndGet();
            return links("[]");
        });

        SyncResult result = reading.syncDependenciesForRepository(SCOPE_ID, repository);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        assertThat(reads).hasValue(250);
    }

    @Test
    void shouldReportWarningsWhenSomeIssueLinksCannotBeRead() {
        List<GitLabIssue> issues = issues(3);
        GitLabIssueDependencySyncService reading = serviceAnswering(
                issues,
                request -> request.url().getPath().endsWith("/issues/2/links")
                        ? ClientResponse.create(HttpStatus.INTERNAL_SERVER_ERROR)
                                .build()
                        : links("[]"));

        SyncResult result = reading.syncDependenciesForRepository(SCOPE_ID, repository);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
    }

    @Test
    void shouldStopWhenGitLabMakesTheAddressWait() {
        List<GitLabIssue> issues = issues(5);
        AtomicInteger reads = new AtomicInteger();
        GitLabIssueDependencySyncService reading = serviceAnswering(
                issues,
                request -> reads.incrementAndGet() == 3
                        ? ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                                .header(HttpHeaders.RETRY_AFTER, "60")
                                .build()
                        : links("[]"));

        SyncResult result = reading.syncDependenciesForRepository(SCOPE_ID, repository);

        assertThat(result.status()).isEqualTo(SyncResult.Status.ABORTED_RATE_LIMIT);
        assertThat(reads).hasValue(3);
    }

    /** Each read asks three times during an outage, so a pass over every issue would wait for each of them. */
    @Test
    void shouldStopAfterTheSecondIssueWhenGitLabIsDown() {
        AtomicInteger requests = new AtomicInteger();
        GitLabIssueDependencySyncService reading = serviceAnswering(issues(1000), request -> {
            requests.incrementAndGet();
            return ClientResponse.create(HttpStatus.SERVICE_UNAVAILABLE).build();
        });

        SyncResult result = reading.syncDependenciesForRepository(SCOPE_ID, repository);

        assertThat(result.status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        assertThat(requests).hasValue(2 * 3);
    }

    @Test
    void shouldReadTheOtherIssuesWhenASingleOneAlwaysFails() {
        AtomicInteger answered = new AtomicInteger();
        GitLabIssueDependencySyncService reading = serviceAnswering(issues(10), request -> {
            if (request.url().getPath().endsWith("/issues/3/links"))
                return ClientResponse.create(HttpStatus.INTERNAL_SERVER_ERROR).build();
            answered.incrementAndGet();
            return links("[]");
        });

        SyncResult result = reading.syncDependenciesForRepository(SCOPE_ID, repository);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
        assertThat(answered).hasValue(9);
    }

    @Test
    void shouldReadTheIssuesBehindTwoNeighboursThatAlwaysFailInALaterPass() {
        Set<String> answered = new HashSet<>();
        GitLabIssueDependencySyncService reading = serviceAnswering(issues(10), request -> {
            String path = request.url().getPath();
            if (path.matches(".*/issues/[34]/links"))
                return ClientResponse.create(HttpStatus.INTERNAL_SERVER_ERROR).build();
            answered.add(path);
            return links("[]");
        });

        for (int pass = 0; pass < 50; pass++) reading.syncDependenciesForRepository(SCOPE_ID, repository);

        assertThat(answered).hasSize(8);
    }

    @Test
    void shouldStoreTheLinksOfEachIssueWithTheTokenOfItsOwnRead() {
        var issues = issues(2);
        var renewed = new AtomicReference<GitLabProjectAdmission.ProjectRead>();
        var first = new AtomicLong();
        GitLabIssueDependencySyncService reading = serviceAnswering(issues, request -> {
            if (renewed.get() == null) {
                first.set(request.url().getPath().endsWith("/issues/1/links") ? 1001L : 1002L);
                var start = GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
                renewed.set(GitLabAdmissionTestFixtures.renew(projectAdmission, start));
            }
            return links("[]");
        });

        reading.syncDependenciesForRepository(SCOPE_ID, repository);

        verify(issueRepository, never()).lockById(first.get());
        verify(issueRepository).lockById(first.get() == 1001L ? 1002L : 1001L);
    }

    private List<GitLabIssue> issues(int count) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(number -> {
                    GitLabIssue issue = new GitLabIssue();
                    issue.setId(1000L + number);
                    issue.setIid(number);
                    issue.setProject(repository);
                    return issue;
                })
                .toList();
    }

    private GitLabIssueDependencySyncService serviceAnswering(
            List<GitLabIssue> issues, Function<ClientRequest, ClientResponse> answer) {
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        when(issueRepository.findLive(REPO_ID)).thenReturn(issues);
        return new GitLabIssueDependencySyncService(
                issueRepository,
                repositoryRepository,
                GitLabCallsFixture.answeredBy(
                        SCOPE_ID, "https://gitlab.example", "token", request -> Mono.just(answer.apply(request))),
                mock(ScmWorkItemIndex.class),
                projectAdmission);
    }

    private static ClientResponse links(String body) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    private static Project project() {
        Project project = new Project();
        project.setId(REPO_ID);
        project.setPathWithNamespace("acme/widgets");
        project.setServerId(7L);
        return project;
    }
}
