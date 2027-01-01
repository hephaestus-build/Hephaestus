package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.dto.GitHubCheckSuiteEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.dto.GitHubStatusEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.HeadCheckRunsRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubCheckEventsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private IdentityProviderLookup providerLookup;

    private static final String CHECKED_SHA = "67700adac0c0f02df77fdf1bf037273e7b056aa9";
    private static final String OTHER_SHA = "1".repeat(40);

    @Autowired
    private GitHubCheckSuiteEventHandler checkSuiteHandler;

    @Autowired
    private GitHubStatusEventHandler statusHandler;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ProcessingContextFactory contextFactory;

    @Autowired
    private GitHubHeadCheckProcessor headCheckProcessor;

    @Autowired
    private HeadCheckRunsRecorder checkRunsRecorder;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private GitHubApp installationTokens;

    private IdentityProvider gitProvider;
    private Repository repository;

    private long workspaceId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        gitProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        Organization org = new Organization();
        org.setNativeId(215361191L);
        org.setLogin("HephaestusTest");
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        org.setServerId(Objects.requireNonNull(gitProvider.getId()));
        org = organizationRepository.save(org);
        repository = new Repository();
        repository.setNativeId(1087937297L);
        repository.setName("payload-fixture-repo-renamed");
        repository.setNameWithOwner("HephaestusTest/payload-fixture-repo-renamed");
        repository.setHtmlUrl("https://github.com/HephaestusTest/payload-fixture-repo-renamed");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setOrganization(org);
        repository.setServerId(Objects.requireNonNull(gitProvider.getId()));
        repository = repositoryRepository.save(repository);
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspaceId = workspaceRepository.save(workspace).getId();
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
    }

    @Test
    void shouldReturnTheEventKeys() {
        assertThat(checkSuiteHandler.eventName()).isEqualTo("repository.check_suite");
        assertThat(statusHandler.eventName()).isEqualTo("repository.status");
    }

    @Test
    void shouldFailTheHeadOfEveryPullRequestOnTheCommitWhenASuiteFails() throws Exception {
        PullRequest onHead = persistPullRequest(9, CHECKED_SHA);
        PullRequest elsewhere = persistPullRequest(10, OTHER_SHA);

        handleIn(workspaceId, checkSuiteHandler, load("check_suite.completed", GitHubCheckSuiteEventDTO.class));

        PullRequest checked = pullRequestRepository.findById(onHead.getId()).orElseThrow();
        assertThat(checked.getHeadCheckState()).isEqualTo(CheckState.FAILURE);
        assertThat(checked.getHeadCheckSha()).isEqualTo(CHECKED_SHA);
        PullRequest untouched =
                pullRequestRepository.findById(elsewhere.getId()).orElseThrow();
        assertThat(untouched.getHeadCheckState()).isNull();
    }

    @Test
    void shouldKeepTheStatusPendingOrFailedWhenNoConnectionCanReadTheRollup() throws Exception {
        PullRequest pr = persistPullRequest(9, CHECKED_SHA);

        handleIn(workspaceId, statusHandler, load("status", GitHubStatusEventDTO.class));
        assertThat(pullRequestRepository.findById(pr.getId()).orElseThrow().getHeadCheckState())
                .isEqualTo(CheckState.PENDING);

        handleIn(workspaceId, checkSuiteHandler, load("check_suite.completed", GitHubCheckSuiteEventDTO.class));
        handleIn(workspaceId, statusHandler, load("status", GitHubStatusEventDTO.class));

        assertThat(pullRequestRepository.findById(pr.getId()).orElseThrow().getHeadCheckState())
                .isEqualTo(CheckState.FAILURE);
    }

    @Test
    void shouldStoreTheRunsOfTheHeadWhenACommitStatusOfItEnds() throws Exception {
        PullRequest onHead = persistPullRequest(9, CHECKED_SHA);
        var run = new HeadCheckRuns.Run("ci/jenkins", null, "success", true, null, null, null);
        var read = new HeadCheckRuns(CHECKED_SHA, List.of(run), true, Instant.now(), null);
        GitHubCommitCheckRuns checkRuns = answering(read);
        var handler = new GitHubStatusEventHandler(
                contextFactory,
                headCheckProcessor,
                mock(GitHubPullRequestSyncService.class),
                pullRequestRepository,
                checkRuns,
                checkRunsRecorder,
                transactionTemplate);

        handleIn(workspaceId, handler, load("status", GitHubStatusEventDTO.class));

        PullRequest stored = pullRequestRepository.findById(onHead.getId()).orElseThrow();
        assertThat(stored.getHeadCheckRuns()).isNotNull().satisfies(runs -> {
            assertThat(runs.sha()).isEqualTo(CHECKED_SHA);
            assertThat(runs.runs()).containsExactly(run);
        });
    }

    @Test
    void shouldRecordThatTheChecksFinishedWhenTheLastSuiteOfTheHeadEndsSkipped() throws Exception {
        PullRequest onHead = persistPullRequest(9, CHECKED_SHA);
        var build = new HeadCheckRuns.Run("build", "GitHub Actions", "success", true, null, null, null);
        var docs = new HeadCheckRuns.Run("docs", "GitHub Actions", "skipped", true, null, null, null);
        var read = new HeadCheckRuns(CHECKED_SHA, List.of(build, docs), true, Instant.now(), null);
        GitHubCommitCheckRuns checkRuns = answering(read);
        var handler = new GitHubCheckSuiteEventHandler(
                contextFactory,
                headCheckProcessor,
                mock(GitHubPullRequestSyncService.class),
                pullRequestRepository,
                checkRuns,
                checkRunsRecorder,
                installationTokens,
                transactionTemplate);
        var skipped = (ObjectNode)
                objectMapper.readTree(new ClassPathResource("integrations/github/check_suite.completed.json")
                        .getContentAsString(StandardCharsets.UTF_8));
        ((ObjectNode) skipped.path("check_suite")).put("conclusion", "skipped");

        handleIn(workspaceId, handler, objectMapper.treeToValue(skipped, GitHubCheckSuiteEventDTO.class));

        PullRequest stored = pullRequestRepository.findById(onHead.getId()).orElseThrow();
        assertThat(stored.getHeadCheckRuns())
                .isNotNull()
                .satisfies(runs -> assertThat(runs.runs()).containsExactly(build, docs));
        assertThat(stored.getHeadCheckState()).isNull();
        assertThat(events.stream(
                        ScmDomainEvent.PullRequestChecksCompleted.class,
                        completed -> completed.pullRequest().id(),
                        onHead.getId()))
                .hasSize(1);
    }

    @Test
    void shouldLeaveTheHeadAsItIsWhenHephaestusOwnSuiteEnds() throws Exception {
        PullRequest onHead = persistPullRequest(9, CHECKED_SHA);
        GitHubCommitCheckRuns checkRuns = mock(GitHubCommitCheckRuns.class);
        var ownApp = mock(GitHubApp.class);
        when(ownApp.appId()).thenReturn(4242L);
        var handler = new GitHubCheckSuiteEventHandler(
                contextFactory,
                headCheckProcessor,
                mock(GitHubPullRequestSyncService.class),
                pullRequestRepository,
                checkRuns,
                checkRunsRecorder,
                ownApp,
                transactionTemplate);
        var own = (ObjectNode)
                objectMapper.readTree(new ClassPathResource("integrations/github/check_suite.completed.json")
                        .getContentAsString(StandardCharsets.UTF_8));
        ((ObjectNode) own.path("check_suite")).putObject("app").put("id", 4242);

        handleIn(workspaceId, handler, objectMapper.treeToValue(own, GitHubCheckSuiteEventDTO.class));

        PullRequest stored = pullRequestRepository.findById(onHead.getId()).orElseThrow();
        assertThat(stored.getHeadCheckState()).isNull();
        verifyNoInteractions(checkRuns);
    }

    @Test
    void shouldReadTheRunsOfAnOpenHeadAgainWhenItsStoredListHasNotFinished() {
        // A repository of the same name on GitHub Enterprise must not hide the github.com one.
        var enterprise = gitProviderRepository.save(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://github.example.com"));
        var sameName = new Repository();
        sameName.setNativeId(42L);
        sameName.setName(repository.getName());
        sameName.setNameWithOwner(repository.getNameWithOwner());
        sameName.setHtmlUrl("https://github.example.com/" + repository.getNameWithOwner());
        sameName.setVisibility(Repository.Visibility.PRIVATE);
        sameName.setDefaultBranch("main");
        sameName.setCreatedAt(Instant.now());
        sameName.setUpdatedAt(Instant.now());
        sameName.setServerId(Objects.requireNonNull(enterprise.getId()));
        repositoryRepository.save(sameName);
        PullRequest onHead = persistPullRequest(9, CHECKED_SHA);
        var running = new HeadCheckRuns.Run("build", "GitHub Actions", "in_progress", false, null, null, null);
        onHead.observeHeadCheckRuns(new HeadCheckRuns(CHECKED_SHA, List.of(running), true, Instant.now(), null));
        pullRequestRepository.save(onHead);
        var passed = new HeadCheckRuns.Run("build", "GitHub Actions", "success", true, null, null, null);
        var finished = new HeadCheckRuns(CHECKED_SHA, List.of(passed), true, Instant.now(), null);
        GitHubCommitCheckRuns checkRuns = mock(GitHubCommitCheckRuns.class);
        doAnswer(call -> {
                    call.<Consumer<HeadCheckRuns>>getArgument(3).accept(finished);
                    return null;
                })
                .when(checkRuns)
                .read(eq(1L), eq(repository.getNameWithOwner()), eq(CHECKED_SHA), any(), eq(true));
        var reread = new GitHubHeadCheckRunsReread(
                providerLookup,
                repositoryRepository,
                pullRequestRepository,
                checkRuns,
                checkRunsRecorder,
                Clock.systemUTC());

        reread.reread(1L, repository.getNameWithOwner());

        assertThat(pullRequestRepository.findById(onHead.getId()).orElseThrow().getHeadCheckRuns())
                .isNotNull()
                .satisfies(runs -> assertThat(runs.finished()).isTrue());
        assertThat(events.stream(
                        ScmDomainEvent.PullRequestChecksCompleted.class,
                        completed -> completed.pullRequest().id(),
                        onHead.getId()))
                .hasSize(1);
    }

    private GitHubCommitCheckRuns answering(HeadCheckRuns runs) {
        GitHubCommitCheckRuns checkRuns = mock(GitHubCommitCheckRuns.class);
        doAnswer(call -> {
                    call.<Consumer<HeadCheckRuns>>getArgument(3).accept(runs);
                    return null;
                })
                .when(checkRuns)
                .read(anyLong(), eq(repository.getNameWithOwner()), eq(CHECKED_SHA), any());
        return checkRuns;
    }

    private PullRequest persistPullRequest(int number, String headSha) {
        PullRequest pr = new PullRequest();
        pr.setNativeId(2_871_001_000L + number);
        pr.setNumber(number);
        pr.setTitle("PR #" + number);
        pr.setState(GitHubWork.State.OPEN);
        pr.setRepository(repository);
        pr.setHeadRefOid(headSha);
        pr.setCreatedAt(Instant.now());
        pr.setUpdatedAt(Instant.now());
        pr.setServerId(Objects.requireNonNull(gitProvider.getId()));
        return pullRequestRepository.save(pr);
    }

    private <T> T load(String fixture, Class<T> type) throws IOException {
        String json = new ClassPathResource("integrations/github/" + fixture + ".json")
                .getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, type);
    }
}
