package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.GitCredential;
import de.tum.cit.aet.hephaestus.context.connections.integrations.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitDetailsPersister.Outcome;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitFileChange;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubTestEntities;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.eclipse.jgit.api.Git;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;

class GitHubCommitBackfillServiceTest extends BaseUnitTest {

    private static final RepositoryKey KEY = new RepositoryKey(100L, 1L);
    private static final String CLONE_URL = "https://github.com/owner/repo.git";
    private static final GitCredential CREDENTIAL = GitCredentialFixtures.NOTHING;

    @TempDir
    private Path temporary;

    @Mock
    private GitRepositoryManager gitRepositoryManager;

    @Mock
    private CommitRepository commitRepository;

    @Mock
    private CommitDetailsPersister persister;

    @Mock
    private CommitAuthorResolver authorResolver;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private SourceWrites sourceWrites;

    @Mock
    private GitCredentials credentials;

    private GitHubCommitBackfillService service;

    @BeforeEach
    void setUp() {
        lenient()
                .when(sourceWrites.begin(100L, IntegrationKind.GITHUB))
                .thenReturn(new SourceGrant(100L, new ConnectionFencingToken(5L, IntegrationKind.GITHUB, 2L, 3L)));
        service = service(gitRepositoryManager, sourceWrites);
    }

    private GitHubCommitBackfillService service(GitRepositoryManager git, SourceWrites writes) {
        return new GitHubCommitBackfillService(
                syncTargetProvider, git, credentials, commitRepository, persister, authorResolver, writes);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReadFetchedHistoryWithoutAConfiguredBranchHead(boolean populated) throws Exception {
        Path remote = temporary.resolve("empty.git");
        String expectedSha;
        try (Git source = Git.init()
                .setBare(!populated)
                .setInitialBranch("feature")
                .setDirectory(remote.toFile())
                .call()) {
            if (populated) {
                expectedSha = source.commit()
                        .setSign(false)
                        .setAllowEmpty(true)
                        .setMessage("Reachable feature history")
                        .setAuthor("Test", "test@example.com")
                        .setCommitter("Test", "test@example.com")
                        .call()
                        .name();
            } else {
                assertThat(source.getRepository().getRefDatabase().getRefs()).isEmpty();
                expectedSha = "";
            }
        }
        if (populated) when(persister.persist(any(), any(), any(), any())).thenReturn(Outcome.CAPTURED);
        var localGit = new GitRepositoryManager(
                new GitRepositoryProperties(true, 2, 8L * 1024 * 1024 * 1024, 1L << 40),
                new GitRepositoryLockManager(),
                new FabricLayout(temporary.resolve("fabric").toString()),
                GitTransportFixtures.guarded(),
                new SimpleMeterRegistry());
        var localTransport = spy(localGit);
        doAnswer(invocation -> {
                    localGit.ensureRepository(KEY, remote.toUri().toString(), null);
                    return null;
                })
                .when(localTransport)
                .ensureRepository(eq(KEY), eq(CLONE_URL), any());
        when(credentials.findForSync(100L, 1L, IntegrationKind.GITHUB, CLONE_URL))
                .thenReturn(Optional.of(CREDENTIAL));
        var localService = service(localTransport, SourceWritesFixture.over(new PassThroughTransactionTemplate()));

        assertThat(localService.backfillCommits(syncTarget(), createMockRepository(1L, "owner/repo", "main"), 100L))
                .isEqualTo(populated ? 1 : 0);
        if (populated) {
            ArgumentCaptor<CommitDetails> captured = ArgumentCaptor.forClass(CommitDetails.class);
            verify(persister).persist(captured.capture(), any(), any(), any());
            assertThat(captured.getValue().sha()).isEqualTo(expectedSha);
            assertThat(captured.getValue().message()).isEqualTo("Reachable feature history");
        } else {
            verify(persister, never()).persist(any(), any(), any(), any());
        }
    }

    @Test
    void shouldNotFetchGitWhenRepositoryIsUnavailable() {
        var target = syncTarget();
        when(syncTargetProvider.isRepositoryUnavailable(100L, target.id())).thenReturn(true);
        assertThat(service.backfillCommits(target, GitHubTestEntities.repository(1L, "owner/repo", "main"), 100L))
                .isEqualTo(-1);
        verify(gitRepositoryManager, never()).ensureRepository(any(), any(), any());
    }

    /** Feeds the walk the way JGit does: ask which shas are captured, then hand over each commit. */
    private void stubCommits(List<CommitDetails> commits) {
        doAnswer(invocation -> {
                    Function<List<String>, Set<String>> captured = invocation.getArgument(1);
                    Set<String> existing = captured.apply(
                            commits.stream().map(CommitDetails::sha).toList());
                    Consumer<CommitDetails> consumer = invocation.getArgument(2);
                    commits.stream()
                            .filter(commit -> !existing.contains(commit.sha()))
                            .forEach(consumer);
                    return null;
                })
                .when(gitRepositoryManager)
                .forEachMissingCommit(eq(KEY), any(), any());
    }

    private void stubWalkableRepository() {
        when(gitRepositoryManager.isEnabled()).thenReturn(true);
        when(credentials.findForSync(100L, 5L, IntegrationKind.GITHUB, CLONE_URL))
                .thenReturn(Optional.of(CREDENTIAL));
    }

    private static SyncTarget syncTarget() {
        return SyncTargetTestBuilder.syncTarget()
                .id(1L)
                .scopeId(100L)
                .repositoryNameWithOwner("owner/repo")
                .build();
    }

    private static Repository createMockRepository(Long id, String nameWithOwner, @Nullable String defaultBranch) {
        Repository repo = GitHubTestEntities.repository(id, nameWithOwner, "main");
        repo.setDefaultBranch(defaultBranch);
        repo.setServerId(1L);
        return repo;
    }

    private static CommitDetails createCommitInfo(String sha, String message) {
        return new CommitDetails(
                sha,
                message,
                null,
                "Author",
                "author@test.com",
                Instant.parse("2024-01-15T10:00:00Z"),
                "Committer",
                "committer@test.com",
                Instant.parse("2024-01-15T10:00:00Z"),
                10,
                5,
                1,
                List.of(new CommitDetails.FileChange(
                        "src/Main.java", CommitFileChange.ChangeType.MODIFIED, 10, 5, 15, null)),
                List.of(),
                message);
    }

    @Nested
    class SkipConditions {

        @Test
        @DisplayName("should return -1 when git checkout is disabled")
        void shouldReturnNegativeOneWhenDisabled() {
            when(gitRepositoryManager.isEnabled()).thenReturn(false);
            Repository repo = createMockRepository(1L, "owner/repo", "main");
            SyncTarget target = syncTarget();

            int result = service.backfillCommits(target, repo, 100L);

            assertThat(result).isEqualTo(-1);
            verify(gitRepositoryManager, never()).ensureRepository(any(RepositoryKey.class), anyString(), any());
        }

        @Test
        void shouldCompleteEmptyHistoryWhenDefaultBranchNull() {
            stubWalkableRepository();
            stubCommits(List.of());
            Repository repo = createMockRepository(1L, "owner/repo", null);
            SyncTarget target = syncTarget();

            int result = service.backfillCommits(target, repo, 100L);

            assertThat(result).isEqualTo(0);
            verify(gitRepositoryManager).ensureRepository(eq(KEY), eq(CLONE_URL), any());
        }

        @Test
        void shouldCompleteEmptyHistoryWhenDefaultBranchBlank() {
            stubWalkableRepository();
            stubCommits(List.of());
            Repository repo = createMockRepository(1L, "owner/repo", "  ");
            SyncTarget target = syncTarget();

            int result = service.backfillCommits(target, repo, 100L);

            assertThat(result).isEqualTo(0);
            verify(gitRepositoryManager).ensureRepository(eq(KEY), eq(CLONE_URL), any());
        }

        @Test
        void shouldPropagateAnUnreadableHistoryWalk() {
            stubWalkableRepository();
            doThrow(new GitRepositoryManager.GitOperationException("History walk failed", new RuntimeException()))
                    .when(gitRepositoryManager)
                    .forEachMissingCommit(eq(KEY), any(), any());
            Repository repo = createMockRepository(1L, "owner/repo", "main");
            SyncTarget target = syncTarget();

            assertThatThrownBy(() -> service.backfillCommits(target, repo, 100L))
                    .isInstanceOf(GitRepositoryManager.GitOperationException.class)
                    .hasMessage("History walk failed");
        }
    }

    @Test
    void shouldCountOnlyCapturedCommitsAndContinueTheWalkWhenOneFailsToPersist() {
        stubWalkableRepository();
        when(persister.persist(any(), any(), any(), any())).thenAnswer(invocation -> switch (invocation
                .<CommitDetails>getArgument(0)
                .sha()) {
            case "broken" -> Outcome.FAILED;
            case "existing" -> Outcome.ALREADY_CAPTURED;
            default -> Outcome.CAPTURED;
        });
        List<CommitDetails> commits = List.of(
                createCommitInfo("first", "Commit"),
                createCommitInfo("broken", "Commit"),
                createCommitInfo("existing", "Commit"),
                createCommitInfo("last", "Commit"));
        stubCommits(commits);
        Repository repo = createMockRepository(1L, "owner/repo", "main");

        assertThatThrownBy(() -> service.backfillCommits(syncTarget(), repo, 100L))
                .isInstanceOf(IllegalStateException.class);
        for (CommitDetails commit : commits) verify(persister).persist(eq(commit), eq(repo.ref()), any(), any());
    }

    @Test
    void shouldAskTheRepositoryWhichShasAreCapturedWhenWalking() {
        stubWalkableRepository();
        when(persister.persist(any(), any(), any(), any())).thenReturn(Outcome.CAPTURED);
        stubCommits(List.of(createCommitInfo("first", "Commit"), createCommitInfo("second", "Commit")));

        service.backfillCommits(syncTarget(), createMockRepository(1L, "owner/repo", "main"), 100L);

        verify(commitRepository).findGitDetailsCapturedShas(1L, List.of("first", "second"));
    }

    @Test
    void shouldHandAGraphqlSyncOriginToThePersisterWhenWalking() {
        stubWalkableRepository();
        var grant = new SourceGrant(100L, new ConnectionFencingToken(5L, IntegrationKind.GITHUB, 2L, 3L));
        when(sourceWrites.begin(100L, IntegrationKind.GITHUB)).thenReturn(grant);
        when(persister.persist(any(), any(), any(), any())).thenReturn(Outcome.CAPTURED);
        when(authorResolver.resolveByEmail("author@test.com", 1L, IdentityProviderType.GITHUB))
                .thenReturn(10L);
        when(authorResolver.resolveByEmail("nobody@test.com", 1L, IdentityProviderType.GITHUB))
                .thenReturn(null);
        CommitDetails commitInfo = createCommitInfo("commit1", "Commit");
        stubCommits(List.of(commitInfo));
        Repository repo = createMockRepository(1L, "owner/repo", "main");

        int result = service.backfillCommits(syncTarget(), repo, 100L);

        assertThat(result).isEqualTo(1);
        ArgumentCaptor<CommitDetailsPersister.Origin> origin =
                ArgumentCaptor.forClass(CommitDetailsPersister.Origin.class);
        verify(persister).persist(eq(commitInfo), eq(repo.ref()), origin.capture(), any());
        assertThat(origin.getValue().scopeId()).isEqualTo(100L);
        assertThat(origin.getValue().grant()).isEqualTo(grant);
        assertThat(origin.getValue().dataSource()).isEqualTo(DataSource.GRAPHQL_SYNC);
        assertThat(origin.getValue().provider()).isEqualTo(IdentityProviderType.GITHUB);
        assertThat(origin.getValue().commitUrl().apply("commit1"))
                .isEqualTo("https://github.com/owner/repo/commit/commit1");
        assertThat(origin.getValue().userIdByEmail().apply("author@test.com")).isEqualTo(10L);
        assertThat(origin.getValue().userIdByEmail().apply("nobody@test.com")).isNull();
    }

    @Test
    void shouldReturnZeroWhenTheWalkHandsOverNoCommit() {
        stubWalkableRepository();
        stubCommits(List.of());

        int result = service.backfillCommits(syncTarget(), createMockRepository(1L, "owner/repo", "main"), 100L);

        assertThat(result).isEqualTo(0);
        verify(persister, never()).persist(any(), any(), any(), any());
    }

    @Nested
    class Authentication {

        @Test
        void shouldFetchWithTheCredentialOfTheConnection() {
            stubWalkableRepository();
            stubCommits(List.of());

            backfill();

            verify(gitRepositoryManager).ensureRepository(KEY, CLONE_URL, CREDENTIAL);
        }

        @Test
        void shouldFailWithoutAFetchWhenTheWorkspaceHasNoAccess() {
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            when(credentials.findForSync(100L, 5L, IntegrationKind.GITHUB, CLONE_URL))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(this::backfill)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("The workspace has no GitHub access for a commit backfill");
            verify(gitRepositoryManager, never()).ensureRepository(any(), any(), any());
        }

        private void backfill() {
            service.backfillCommits(syncTarget(), createMockRepository(1L, "owner/repo", "main"), 100L);
        }
    }

    @Nested
    class ErrorHandling {

        @Test
        void shouldPropagateGitOperationException() {
            stubWalkableRepository();
            doThrow(new GitRepositoryManager.GitOperationException("Clone failed", new RuntimeException()))
                    .when(gitRepositoryManager)
                    .ensureRepository(any(RepositoryKey.class), anyString(), any());

            Repository repo = createMockRepository(1L, "owner/repo", "main");
            SyncTarget target = syncTarget();

            assertThatThrownBy(() -> service.backfillCommits(target, repo, 100L))
                    .isInstanceOf(GitRepositoryManager.GitOperationException.class);
        }

        @Test
        void shouldPropagateUnexpectedException() {
            stubWalkableRepository();
            doThrow(new RuntimeException("Unexpected error"))
                    .when(gitRepositoryManager)
                    .ensureRepository(any(RepositoryKey.class), anyString(), any());

            Repository repo = createMockRepository(1L, "owner/repo", "main");
            SyncTarget target = syncTarget();

            assertThatThrownBy(() -> service.backfillCommits(target, repo, 100L))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessage("Unexpected error");
        }
    }
}
