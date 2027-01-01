package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository;

import static de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt.handle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetailsPersister.Outcome;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTestEntities;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit.GitLabCommitMergeRequestLinker;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit.GitLabRepositoryFetch;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.repository.dto.GitLabPushEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabEventPreparation;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteWrites;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.sync.inbox.RejectedInboxWrite;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.UnexpectedRollbackException;

@Tag("unit")
class GitLabPushEventHandlerTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);
    private final GitLabRouteWrites routeWrites = mock(GitLabRouteWrites.class);

    private static final Long PROVIDER_ID = 2L;
    private static final String DEFAULT_SERVER_URL = "https://gitlab.lrz.de";
    private static final GitLabEventPreparation.AdmittedRoute ROUTE =
            new GitLabEventPreparation.AdmittedRoute(1L, 7L, PROVIDER_ID, 42L, "org", new Event.Connection() {});

    @Mock
    private ProjectRepository projects;

    @Mock
    private CommitRepository commitRepository;

    @Mock
    private CommitDetailsPersister persister;

    @Mock
    private GitRepositoryManager gitRepositoryManager;

    @Mock
    private GitLabRepositoryFetch repositoryFetch;

    @Mock
    private CommitAuthorResolver authorResolver;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private GitLabCommitMergeRequestLinker commitMergeRequestLinker;

    private GitLabPushEventHandler handler;
    private IdentityProvider gitLabProvider;

    @BeforeEach
    void setUp() {
        gitLabProvider = new IdentityProvider();
        gitLabProvider.setId(PROVIDER_ID);
        gitLabProvider.setType(IdentityProviderType.GITLAB);
        gitLabProvider.setServerUrl(DEFAULT_SERVER_URL);

        var transactions = new PassThroughTransactionTemplate();
        var pushCommits = new GitLabPushCommits(
                commitRepository,
                persister,
                gitRepositoryManager,
                repositoryFetch,
                authorResolver,
                syncTargetProvider,
                eventPublisher,
                routeWrites,
                transactions,
                projectAdmission);
        handler = new GitLabPushEventHandler(
                projects,
                gitRepositoryManager,
                syncTargetProvider,
                commitMergeRequestLinker,
                routeWrites,
                pushCommits,
                transactions,
                projectAdmission);
    }

    @Test
    void key_returnsPush() {
        assertThat(handler.eventName()).isEqualTo("push");
    }

    @Test
    void shouldWriteNothingWithoutAnAdmittedRoute() {
        var projectInfo = createProjectInfo(42L, "org/proj");
        Project repo = activeLocalGitProject(projectInfo);

        handle(handler, createPushEvent(projectInfo));

        verify(projects, never()).findByServerIdAndPathWithNamespace(anyLong(), anyString());
        verify(commitMergeRequestLinker, never()).linkCommits(any(), eq(repo), any(), any());
    }

    @Test
    void shouldSkipAProjectOutsideTheConnectedGroup() {
        var projectInfo = createProjectInfo(42L, "other/proj");

        onRoute(createPushEvent(projectInfo));

        verify(projects, never()).findByServerIdAndPathWithNamespace(anyLong(), anyString());
    }

    @Test
    void shouldSkipAProjectAdmissionDoesNotAdmit() {
        var projectInfo = createProjectInfo(42L, "org/proj");
        Project repo = activeLocalGitProject(projectInfo);
        when(routeWrites.admitProject(ROUTE, repo)).thenReturn(false);

        onRoute(createPushEvent(projectInfo));

        verify(commitMergeRequestLinker, never()).linkCommits(any(), eq(repo), any(), any());
    }

    @Test
    void shouldNotWalkCommitStatisticsForADeletedBranch() {
        var projectInfo = new GitLabPushEventDTO.ProjectInfo(
                1L, "proj", null, "https://gitlab.com/org/proj", null, "org/proj", "main", 0);
        var pushEvent = new GitLabPushEventDTO(
                "push",
                "refs/heads/feature-branch",
                "abc123",
                "0000000000000000000000000000000000000000", // branch deletion
                null,
                1L,
                projectInfo,
                0,
                null);

        onRoute(pushEvent);

        verify(gitRepositoryManager, never()).forEachCommitInRange(any(), any(), any(), any(), any());
    }

    @Test
    void nullProject_skipsProcessing() {
        var pushEvent = new GitLabPushEventDTO(
                "push",
                "refs/heads/main",
                "before",
                "after",
                "after",
                null,
                null, // null project
                0,
                null);

        onRoute(pushEvent);

        verify(projects, never()).findByServerIdAndPathWithNamespace(anyLong(), anyString());
    }

    @Test
    void batchedLinker_runsOncePerPush() {
        var projectInfo = createProjectInfo(42L, "org/proj");
        Project repo = new Project();
        repo.setId(42L);
        repo.setPathWithNamespace("org/proj");
        var originalRead = permitPush(projectInfo, repo);

        var pushEvent = new GitLabPushEventDTO(
                "push",
                "refs/heads/main",
                "before",
                "after",
                "after",
                42L,
                projectInfo,
                3, // three commits in push
                null);

        onRoute(pushEvent);

        // ONE batched GraphQL call, not one per commit.
        verify(commitMergeRequestLinker, times(1)).linkCommits(eq(7L), eq(repo), any(), eq(originalRead));
    }

    @Test
    void shouldFallBackToWebhookWithNullStatsWhenOneCommitCaptureFails() {
        var projectInfo = createProjectInfo(42L, "org/proj");
        Project repo = activeLocalGitProject(projectInfo);
        when(repositoryFetch.fetch(new RepositoryKey(7L, 42L), "org/proj", 1L)).thenReturn(DEFAULT_SERVER_URL);
        doAnswer(invocation -> {
                    Consumer<CommitDetails> consumer = invocation.getArgument(4);
                    consumer.accept(capturedCommit("fine"));
                    consumer.accept(capturedCommit("broken"));
                    return null;
                })
                .when(gitRepositoryManager)
                .forEachCommitInRange(eq(new RepositoryKey(7L, 42L)), eq("before"), eq("after"), any(), any());
        when(persister.persist(any(), eq(repo.ref()), any(), any()))
                .thenAnswer(invocation ->
                        "broken".equals(invocation.<CommitDetails>getArgument(0).sha())
                                ? Outcome.FAILED
                                : Outcome.CAPTURED);
        var pushEvent = new GitLabPushEventDTO(
                "push",
                "refs/heads/main",
                "before",
                "after",
                "after",
                42L,
                projectInfo,
                1,
                List.of(webhookCommit("broken")));

        onRoute(pushEvent);

        verify(commitRepository)
                .upsertPushedCommit(
                        argThat(pushed ->
                                Objects.equals(pushed.sha(), "broken") && Objects.equals(pushed.repositoryId(), 42L)),
                        eq(0),
                        any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"main", "feature"})
    void shouldFetchTheProjectWhenABranchIsPushed(String branch) {
        var projectInfo = createProjectInfo(42L, "org/proj");
        activeLocalGitProject(projectInfo);
        when(repositoryFetch.fetch(new RepositoryKey(7L, 42L), "org/proj", 1L)).thenReturn(DEFAULT_SERVER_URL);

        onRoute(new GitLabPushEventDTO(
                "push",
                "refs/heads/" + branch,
                "before",
                "after",
                "after",
                42L,
                projectInfo,
                1,
                List.of(webhookCommit("after"))));

        verify(repositoryFetch).fetch(new RepositoryKey(7L, 42L), "org/proj", 1L);
    }

    @Test
    void shouldHandOnTheNeighboursWhenOneCommitRollsBackTheTransactionItJoined() {
        var projectInfo = createProjectInfo(42L, "org/proj");
        Project repo = activeLocalGitProject(projectInfo);
        when(repositoryFetch.fetch(new RepositoryKey(7L, 42L), "org/proj", 1L)).thenReturn(DEFAULT_SERVER_URL);
        walkHandsOn("rolled back", "refused at the flush", "fine");
        when(persister.persist(any(), eq(repo.ref()), any(), any()))
                .thenAnswer(call -> switch (call.<CommitDetails>getArgument(0).sha()) {
                    case "rolled back" -> throw new UnexpectedRollbackException("fixture commit failed");
                    case "refused at the flush" -> throw new DataIntegrityViolationException("fixture row refused");
                    default -> Outcome.CAPTURED;
                });
        var pushEvent = createPushEvent(projectInfo, webhookCommit("rolled back"));

        onRoute(pushEvent);

        verify(persister).persist(eq(capturedCommit("fine")), eq(repo.ref()), any(), any());
        verify(commitRepository)
                .upsertPushedCommit(argThat(pushed -> Objects.equals(pushed.sha(), "rolled back")), eq(0), any());
        verify(commitMergeRequestLinker).linkCommits(eq(7L), eq(repo), any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPersistWebhookCommitsWhenGitCannotBeRead(boolean fetchFails) {
        var projectInfo = createProjectInfo(42L, "org/proj");
        activeLocalGitProject(projectInfo);
        var failure = new GitOperationException("fixture git failure", new IOException());
        if (fetchFails) {
            when(repositoryFetch.fetch(any(), any(), anyLong())).thenThrow(failure);
        } else {
            when(repositoryFetch.fetch(new RepositoryKey(7L, 42L), "org/proj", 1L))
                    .thenReturn(DEFAULT_SERVER_URL);
            doThrow(failure).when(gitRepositoryManager).forEachCommitInRange(any(), any(), any(), any(), any());
        }

        onRoute(createPushEvent(projectInfo, webhookCommit("sha1")));

        verify(commitRepository)
                .upsertPushedCommit(argThat(pushed -> Objects.equals(pushed.sha(), "sha1")), eq(0), any());
    }

    @Test
    void shouldPersistWebhookCommitsWhenLocalGitHasNoAfterSha() {
        var projectInfo = createProjectInfo(42L, "org/proj");
        activeLocalGitProject(projectInfo);
        var pushEvent = new GitLabPushEventDTO(
                "push", "refs/heads/main", "before", null, null, 42L, projectInfo, 1, List.of(webhookCommit("sha1")));

        onRoute(pushEvent);

        verify(gitRepositoryManager, never()).forEachCommitInRange(any(), any(), any(), any(), any());
        verify(commitRepository)
                .upsertPushedCommit(
                        argThat(pushed ->
                                Objects.equals(pushed.sha(), "sha1") && Objects.equals(pushed.repositoryId(), 42L)),
                        eq(0),
                        any());
    }

    @ParameterizedTest
    @MethodSource(RejectedInboxWrite.REFUSALS)
    void shouldPropagateARejectedLocalCaptureWithoutLoggingOrFallingBack(RuntimeException rejected) {
        var project = createProjectInfo(42L, "org/proj");
        Project repo = activeLocalGitProject(project);
        when(repositoryFetch.fetch(new RepositoryKey(7L, 42L), "org/proj", 1L)).thenReturn(DEFAULT_SERVER_URL);
        walkHandsOn("blocked", "next");
        when(persister.persist(any(), eq(repo.ref()), any(), any())).thenAnswer(call -> {
            call.<EventSteps>getArgument(3).claim("capture");
            return Outcome.CAPTURED;
        });
        var message = createPushEvent(project, webhookCommit("blocked"));
        try (var logs = new LogCapture(GitLabPushEventHandler.class);
                var commitLogs = new LogCapture(GitLabPushCommits.class)) {
            assertThatThrownBy(() -> RejectedInboxWrite.during(rejected, attempt -> onRoute(message, attempt)))
                    .isSameAs(rejected);
            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
            assertThat(commitLogs.messagesAtLeast(Level.WARN)).isEmpty();
        }
        verify(persister).persist(any(), any(), any(), any());
        verify(commitRepository, never()).upsertPushedCommit(any(), anyInt(), any());
        verify(commitMergeRequestLinker, never()).linkCommits(any(), any(), any(), any());
    }

    @ParameterizedTest
    @MethodSource(RejectedInboxWrite.REFUSALS)
    void shouldPropagateARejectedWebhookWriteWithoutAnAdapterWarning(RuntimeException rejected) {
        var project = createProjectInfo(42L, "org/proj");
        activeLocalGitProject(project);
        var event = new GitLabPushEventDTO(
                "push", "refs/heads/main", "before", null, null, 42L, project, 1, List.of(webhookCommit("blocked")));
        var message = event;
        try (var logs = new LogCapture(GitLabPushEventHandler.class);
                var commitLogs = new LogCapture(GitLabPushCommits.class)) {
            assertThatThrownBy(() -> RejectedInboxWrite.during(rejected, attempt -> onRoute(message, attempt)))
                    .isSameAs(rejected);
            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
            assertThat(commitLogs.messagesAtLeast(Level.WARN)).isEmpty();
        }
        verify(commitMergeRequestLinker, never()).linkCommits(any(), any(), any(), any());
    }

    // Helpers

    private GitLabPushEventDTO.ProjectInfo createProjectInfo(Long id, String pathWithNamespace) {
        return new GitLabPushEventDTO.ProjectInfo(
                id, "proj", null, "https://gitlab.com/" + pathWithNamespace, null, pathWithNamespace, "main", 0);
    }

    private GitLabPushEventDTO createPushEvent(
            GitLabPushEventDTO.ProjectInfo projectInfo, GitLabPushEventDTO.CommitInfo... commits) {
        return new GitLabPushEventDTO(
                "push",
                "refs/heads/main",
                "before",
                "after",
                "after",
                projectInfo.id(),
                projectInfo,
                1,
                List.of(commits));
    }

    /** The walk hands on these commits in order, as the clone does. */
    private void walkHandsOn(String... shas) {
        doAnswer(call -> {
                    Consumer<CommitDetails> consumer = call.getArgument(4);
                    for (String sha : shas) consumer.accept(capturedCommit(sha));
                    return null;
                })
                .when(gitRepositoryManager)
                .forEachCommitInRange(any(), any(), any(), any(), any());
    }

    private GitLabProjectAdmission.ProjectRead permitPush(
            GitLabPushEventDTO.ProjectInfo projectInfo, Project repository) {
        String path = Objects.requireNonNull(projectInfo.pathWithNamespace());
        repository.setPathWithNamespace(path);
        repository.setNativeId(Objects.requireNonNull(projectInfo.id()));
        repository.setServerId(Objects.requireNonNull(gitLabProvider.getId()));
        lenient()
                .when(projects.findByServerIdAndPathWithNamespace(PROVIDER_ID, path))
                .thenReturn(Optional.of(repository));
        lenient().when(projects.findById(repository.getId())).thenReturn(Optional.of(repository));
        lenient().when(routeWrites.admitProject(ROUTE, repository)).thenReturn(true);
        lenient().when(routeWrites.holdActive(ROUTE)).thenReturn(true);
        return GitLabAdmissionTestFixtures.permit(projectAdmission, 7L, repository, 7L);
    }

    /** A repository in an active scope with local git enabled: the handler walks default-branch pushes. */
    private Project activeLocalGitProject(GitLabPushEventDTO.ProjectInfo projectInfo) {
        Project repo = GitLabTestEntities.project(42L, "org/proj", "main");
        permitPush(projectInfo, repo);
        lenient()
                .when(syncTargetProvider.isScopeActiveForSync(7L, IntegrationKind.GITLAB))
                .thenReturn(true);
        lenient().when(gitRepositoryManager.isEnabled()).thenReturn(true);
        return repo;
    }

    /** Delivers {@code event} as admission would, on the connection route of the group {@code org}. */
    private void onRoute(GitLabPushEventDTO event) {
        onRoute(event, TestEventAttempt.receivedAt(Instant.now()));
    }

    private void onRoute(GitLabPushEventDTO event, EventSteps attempt) {
        GitLabRouteTestFixtures.handle(ROUTE, Map.of(), null, () -> TestEventAttempt.handle(handler, event, attempt));
    }

    private static CommitDetails capturedCommit(String sha) {
        return new CommitDetails(
                sha,
                "msg",
                null,
                "Author",
                "author@test.com",
                Instant.parse("2024-01-15T10:30:00Z"),
                "Committer",
                "committer@test.com",
                Instant.parse("2024-01-15T10:30:00Z"),
                0,
                0,
                0,
                List.of(),
                List.of(),
                "msg");
    }

    private static GitLabPushEventDTO.CommitInfo webhookCommit(String sha) {
        return new GitLabPushEventDTO.CommitInfo(
                sha,
                "msg",
                "msg",
                "2024-01-15T10:30:00Z",
                "https://gitlab.lrz.de/org/proj/-/commit/" + sha,
                new GitLabPushEventDTO.AuthorInfo("Author", "author@test.com"),
                List.of("file.txt"),
                List.of(),
                List.of());
    }
}
