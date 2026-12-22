package de.tum.cit.aet.hephaestus.work.scm.gitlab.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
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
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.WebhookDeliveryAuthority.Proof;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryInbox;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.RejectedInboxWrite;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister.Outcome;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.commit.GitLabCommitMergeRequestLinker;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService.ServerAccess;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.repository.dto.GitLabPushEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabEventInterceptor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabRouteWrites;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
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
    private static final GitLabEventInterceptor.AdmittedRoute ROUTE =
            new GitLabEventInterceptor.AdmittedRoute(1L, 7L, PROVIDER_ID, 42L, "org", new Proof(UUID.randomUUID(), 0));

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private CommitRepository commitRepository;

    @Mock
    private CommitDetailsPersister persister;

    @Mock
    private GitRepositoryManager gitRepositoryManager;

    @Mock
    private GitLabTokenService tokenService;

    @Mock
    private CommitAuthorResolver authorResolver;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private GitLabCommitMergeRequestLinker commitMergeRequestLinker;

    @Mock
    private EventPayloadDeserializer deserializer;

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
                tokenService,
                authorResolver,
                syncTargetProvider,
                eventPublisher,
                routeWrites,
                transactions,
                projectAdmission);
        handler = new GitLabPushEventHandler(
                repositoryRepository,
                gitRepositoryManager,
                syncTargetProvider,
                commitMergeRequestLinker,
                routeWrites,
                pushCommits,
                deserializer,
                transactions,
                projectAdmission);
    }

    @Test
    void key_returnsPush() {
        assertThat(handler.key().eventType()).isEqualTo("push");
    }

    @Test
    void shouldWriteNothingWithoutAnAdmittedRoute() throws IOException {
        var projectInfo = createProjectInfo(42L, "org/proj");
        Repository repo = activeLocalGitRepository(projectInfo);

        handler.onMessage(mockMessage("gitlab.?connection.1.push", createPushEvent(projectInfo)));

        verify(repositoryRepository, never()).findByNameWithOwnerAndProviderId(anyString(), any());
        verify(commitMergeRequestLinker, never()).linkCommits(any(), eq(repo), any(), any());
    }

    @Test
    void shouldSkipAProjectOutsideTheConnectedGroup() throws IOException {
        var projectInfo = createProjectInfo(42L, "other/proj");

        onRoute(mockMessage("gitlab.?connection.1.push", createPushEvent(projectInfo)));

        verify(repositoryRepository, never()).findByNameWithOwnerAndProviderId(anyString(), any());
    }

    @Test
    void shouldSkipAProjectAdmissionDoesNotAdmit() throws IOException {
        var projectInfo = createProjectInfo(42L, "org/proj");
        Repository repo = activeLocalGitRepository(projectInfo);
        when(routeWrites.admitRepository(ROUTE, repo)).thenReturn(false);

        onRoute(mockMessage("gitlab.?connection.1.push", createPushEvent(projectInfo)));

        verify(commitMergeRequestLinker, never()).linkCommits(any(), eq(repo), any(), any());
    }

    @Test
    void shouldNotWalkCommitStatisticsForADeletedBranch() throws IOException {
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

        onRoute(mockMessage("gitlab.?connection.1.push", pushEvent));

        verify(gitRepositoryManager, never()).forEachCommitInRange(any(), any(), any(), any(), any());
    }

    @Test
    void nullProject_skipsProcessing() throws IOException {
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

        onRoute(mockMessage("gitlab.?connection.1.push", pushEvent));

        verify(repositoryRepository, never()).findByNameWithOwnerAndProviderId(anyString(), any());
    }

    @Test
    void batchedLinker_runsOncePerPush() throws IOException {
        var projectInfo = createProjectInfo(42L, "org/proj");
        Repository repo = new Repository();
        repo.setId(42L);
        repo.setNameWithOwner("org/proj");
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

        onRoute(mockMessage("gitlab.?connection.1.push", pushEvent));

        // ONE batched GraphQL call, not one per commit.
        verify(commitMergeRequestLinker, times(1)).linkCommits(eq(7L), eq(repo), any(), eq(originalRead));
    }

    @Test
    void shouldFallBackToWebhookWithNullStatsWhenOneCommitCaptureFails() throws IOException {
        var projectInfo = createProjectInfo(42L, "org/proj");
        Repository repo = activeLocalGitRepository(projectInfo);
        when(tokenService.access(7L)).thenReturn(new ServerAccess(DEFAULT_SERVER_URL, "glpat-token"));
        doAnswer(invocation -> {
                    Consumer<CommitDetails> consumer = invocation.getArgument(4);
                    consumer.accept(capturedCommit("fine"));
                    consumer.accept(capturedCommit("broken"));
                    return null;
                })
                .when(gitRepositoryManager)
                .forEachCommitInRange(eq(new RepositoryKey(7L, 42L)), eq("before"), eq("after"), any(), any());
        when(persister.persist(any(), eq(repo), any()))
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

        onRoute(mockMessage("gitlab.?connection.1.push", pushEvent));

        verify(commitRepository)
                .upsertPushedCommit(
                        argThat(pushed ->
                                Objects.equals(pushed.sha(), "broken") && Objects.equals(pushed.repositoryId(), 42L)),
                        eq(0),
                        any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"main", "feature"})
    void shouldFetchWithTheServerAndTokenOfOneReadWhenABranchIsPushed(String branch) throws IOException {
        var projectInfo = createProjectInfo(42L, "org/proj");
        activeLocalGitRepository(projectInfo);
        when(tokenService.access(7L)).thenReturn(new ServerAccess(DEFAULT_SERVER_URL, "glpat-token"));

        onRoute(mockMessage(
                "gitlab.?connection.1.push",
                new GitLabPushEventDTO(
                        "push",
                        "refs/heads/" + branch,
                        "before",
                        "after",
                        "after",
                        42L,
                        projectInfo,
                        1,
                        List.of(webhookCommit("after")))));

        verify(gitRepositoryManager)
                .ensureRepository(new RepositoryKey(7L, 42L), DEFAULT_SERVER_URL + "/org/proj.git", "glpat-token");
    }

    @Test
    void shouldHandOnTheNeighboursWhenOneCommitRollsBackTheTransactionItJoined() throws IOException {
        var projectInfo = createProjectInfo(42L, "org/proj");
        Repository repo = activeLocalGitRepository(projectInfo);
        when(tokenService.access(7L)).thenReturn(new ServerAccess(DEFAULT_SERVER_URL, "fixture-token"));
        walkHandsOn("rolled back", "refused at the flush", "fine");
        when(persister.persist(any(), eq(repo), any()))
                .thenAnswer(call -> switch (call.<CommitDetails>getArgument(0).sha()) {
                    case "rolled back" -> throw new UnexpectedRollbackException("fixture commit failed");
                    case "refused at the flush" -> throw new DataIntegrityViolationException("fixture row refused");
                    default -> Outcome.CAPTURED;
                });
        var pushEvent = createPushEvent(projectInfo, webhookCommit("rolled back"));

        onRoute(mockMessage("gitlab.?connection.1.push", pushEvent));

        verify(persister).persist(eq(capturedCommit("fine")), eq(repo), any());
        verify(commitRepository)
                .upsertPushedCommit(argThat(pushed -> Objects.equals(pushed.sha(), "rolled back")), eq(0), any());
        verify(commitMergeRequestLinker).linkCommits(eq(7L), eq(repo), any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPersistWebhookCommitsWhenGitCannotBeRead(boolean fetchFails) throws IOException {
        var projectInfo = createProjectInfo(42L, "org/proj");
        activeLocalGitRepository(projectInfo);
        when(tokenService.access(7L)).thenReturn(new ServerAccess(DEFAULT_SERVER_URL, "fixture-token"));
        var git = doThrow(new GitOperationException("fixture git failure", new IOException()))
                .when(gitRepositoryManager);
        if (fetchFails) git.ensureRepository(any(RepositoryKey.class), any(), any());
        else git.forEachCommitInRange(any(), any(), any(), any(), any());

        onRoute(mockMessage("gitlab.?connection.1.push", createPushEvent(projectInfo, webhookCommit("sha1"))));

        verify(commitRepository)
                .upsertPushedCommit(argThat(pushed -> Objects.equals(pushed.sha(), "sha1")), eq(0), any());
    }

    @Test
    void shouldPersistWebhookCommitsWhenLocalGitHasNoAfterSha() throws IOException {
        var projectInfo = createProjectInfo(42L, "org/proj");
        activeLocalGitRepository(projectInfo);
        var pushEvent = new GitLabPushEventDTO(
                "push", "refs/heads/main", "before", null, null, 42L, projectInfo, 1, List.of(webhookCommit("sha1")));

        onRoute(mockMessage("gitlab.?connection.1.push", pushEvent));

        verify(gitRepositoryManager, never()).forEachCommitInRange(any(), any(), any(), any(), any());
        verify(commitRepository)
                .upsertPushedCommit(
                        argThat(pushed ->
                                Objects.equals(pushed.sha(), "sha1") && Objects.equals(pushed.repositoryId(), 42L)),
                        eq(0),
                        any());
    }

    @Test
    void nonPushSubject_rejected() throws IOException {
        ProviderEvent msg = mock(ProviderEvent.class);
        when(msg.subject()).thenReturn("gitlab.org.proj.merge_request");

        handler.onMessage(msg);

        verify(deserializer, never()).deserialize(any(), any());
    }

    @ParameterizedTest
    @MethodSource(RejectedInboxWrite.REFUSALS)
    void shouldPropagateARejectedLocalCaptureWithoutLoggingOrFallingBack(RuntimeException rejected) throws IOException {
        var project = createProjectInfo(42L, "org/proj");
        Repository repo = activeLocalGitRepository(project);
        when(tokenService.access(7L)).thenReturn(new ServerAccess(DEFAULT_SERVER_URL, "fixture-token"));
        walkHandsOn("blocked", "next");
        when(persister.persist(any(), eq(repo), any())).thenAnswer(call -> {
            DeliveryInbox.current().claim("capture");
            return Outcome.CAPTURED;
        });
        var message = mockMessage("gitlab.?connection.1.push", createPushEvent(project, webhookCommit("blocked")));
        try (var logs = new LogCapture(GitLabPushEventHandler.class);
                var commitLogs = new LogCapture(GitLabPushCommits.class)) {
            assertThatThrownBy(() -> RejectedInboxWrite.during(rejected, () -> onRoute(message)))
                    .isSameAs(rejected);
            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
            assertThat(commitLogs.messagesAtLeast(Level.WARN)).isEmpty();
        }
        verify(persister).persist(any(), any(), any());
        verify(commitRepository, never()).upsertPushedCommit(any(), anyInt(), any());
        verify(commitMergeRequestLinker, never()).linkCommits(any(), any(), any(), any());
    }

    @ParameterizedTest
    @MethodSource(RejectedInboxWrite.REFUSALS)
    void shouldPropagateARejectedWebhookWriteWithoutAnAdapterWarning(RuntimeException rejected) throws IOException {
        var project = createProjectInfo(42L, "org/proj");
        activeLocalGitRepository(project);
        var event = new GitLabPushEventDTO(
                "push", "refs/heads/main", "before", null, null, 42L, project, 1, List.of(webhookCommit("blocked")));
        var message = mockMessage("gitlab.?connection.1.push", event);
        try (var logs = new LogCapture(GitLabPushEventHandler.class);
                var commitLogs = new LogCapture(GitLabPushCommits.class)) {
            assertThatThrownBy(() -> RejectedInboxWrite.during(rejected, () -> onRoute(message)))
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
            GitLabPushEventDTO.ProjectInfo projectInfo, Repository repository) {
        String path = Objects.requireNonNull(projectInfo.pathWithNamespace());
        repository.setNameWithOwner(path);
        repository.setNativeId(Objects.requireNonNull(projectInfo.id()));
        repository.setProviderId(Objects.requireNonNull(gitLabProvider.getId()));
        lenient()
                .when(repositoryRepository.findByNameWithOwnerAndProviderId(path, PROVIDER_ID))
                .thenReturn(Optional.of(repository));
        lenient()
                .when(repositoryRepository.findByIdWithOrganization(repository.getId()))
                .thenReturn(Optional.of(repository));
        lenient().when(routeWrites.admitRepository(ROUTE, repository)).thenReturn(true);
        lenient().when(routeWrites.holdActive(ROUTE)).thenReturn(true);
        return GitLabAdmissionTestFixtures.permit(projectAdmission, 7L, repository, 7L);
    }

    /** A repository in an active scope with local git enabled: the handler walks default-branch pushes. */
    private Repository activeLocalGitRepository(GitLabPushEventDTO.ProjectInfo projectInfo) {
        Repository repo = TestEntities.repository(42L, "org/proj", "main");
        permitPush(projectInfo, repo);
        lenient().when(syncTargetProvider.isScopeActiveForSync(7L)).thenReturn(true);
        lenient().when(gitRepositoryManager.isEnabled()).thenReturn(true);
        return repo;
    }

    /** Delivers {@code msg} as admission would, on the connection route of the group {@code org}. */
    private void onRoute(ProviderEvent msg) {
        GitLabRouteTestFixtures.handle(ROUTE, Map.of(), null, () -> handler.onMessage(msg));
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

    private ProviderEvent mockMessage(String subject, GitLabPushEventDTO event) throws IOException {
        ProviderEvent msg = mock(ProviderEvent.class);
        when(msg.subject()).thenReturn(subject);
        when(deserializer.deserialize(msg, GitLabPushEventDTO.class)).thenReturn(event);
        return msg;
    }
}
