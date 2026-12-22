package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister.Outcome;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitFileChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetTestBuilder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.eclipse.jgit.api.Git;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class GitHubCommitBackfillServiceTest extends BaseUnitTest {

    private static final RepositoryKey KEY = new RepositoryKey(100L, 1L);

    @TempDir
    private Path temporary;

    @Mock
    private GitRepositoryManager gitRepositoryManager;

    @Mock
    private InstallationTokenProvider tokenProvider;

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

    @InjectMocks
    private GitHubCommitBackfillService service;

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
        if (populated) when(persister.persist(any(), any(), any())).thenReturn(Outcome.CAPTURED);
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
                .ensureRepository(eq(KEY), eq("https://github.com/owner/repo.git"), any());
        var localService = new GitHubCommitBackfillService(
                syncTargetProvider,
                localTransport,
                tokenProvider,
                commitRepository,
                persister,
                authorResolver,
                SourceWritesFixture.over(new PassThroughTransactionTemplate()));

        assertThat(localService.backfillCommits(
                        createSyncTarget(AuthMode.PERSONAL_ACCESS_TOKEN),
                        createMockRepository(1L, "owner/repo", "main"),
                        100L))
                .isEqualTo(populated ? 1 : 0);
        if (populated) {
            ArgumentCaptor<CommitDetails> captured = ArgumentCaptor.forClass(CommitDetails.class);
            verify(persister).persist(captured.capture(), any(), any());
            assertThat(captured.getValue().sha()).isEqualTo(expectedSha);
            assertThat(captured.getValue().message()).isEqualTo("Reachable feature history");
        } else {
            verify(persister, never()).persist(any(), any(), any());
        }
    }

    @Test
    void shouldNotFetchGitWhenRepositoryIsUnavailable() {
        var target = createSyncTarget(AuthMode.PERSONAL_ACCESS_TOKEN);
        when(syncTargetProvider.isRepositoryUnavailable(100L, target.id())).thenReturn(true);
        assertThat(service.backfillCommits(target, TestEntities.repository(1L, "owner/repo", "main"), 100L))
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
    }

    private static SyncTarget createSyncTarget(AuthMode authMode) {
        var builder = SyncTargetTestBuilder.syncTarget()
                .id(1L)
                .scopeId(100L)
                .authMode(authMode)
                .repositoryNameWithOwner("owner/repo");
        if (authMode == AuthMode.INSTALLATION_APP) builder.installationId(42L);
        if (authMode == AuthMode.PERSONAL_ACCESS_TOKEN) builder.personalAccessToken("ghp_test_token");
        return builder.build();
    }

    private static Repository createMockRepository(Long id, String nameWithOwner, @Nullable String defaultBranch) {
        Repository repo = TestEntities.repository(id, nameWithOwner, "main");
        repo.setDefaultBranch(defaultBranch);
        repo.setProviderId(1L);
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
            SyncTarget target = createSyncTarget(AuthMode.INSTALLATION_APP);

            int result = service.backfillCommits(target, repo, 100L);

            assertThat(result).isEqualTo(-1);
            verify(gitRepositoryManager, never()).ensureRepository(any(RepositoryKey.class), anyString(), any());
        }

        @Test
        void shouldCompleteEmptyHistoryWhenDefaultBranchNull() {
            stubWalkableRepository();
            stubCommits(List.of());
            Repository repo = createMockRepository(1L, "owner/repo", null);
            SyncTarget target = createSyncTarget(AuthMode.INSTALLATION_APP);

            int result = service.backfillCommits(target, repo, 100L);

            assertThat(result).isEqualTo(0);
            verify(gitRepositoryManager).ensureRepository(eq(KEY), eq("https://github.com/owner/repo.git"), any());
        }

        @Test
        void shouldCompleteEmptyHistoryWhenDefaultBranchBlank() {
            stubWalkableRepository();
            stubCommits(List.of());
            Repository repo = createMockRepository(1L, "owner/repo", "  ");
            SyncTarget target = createSyncTarget(AuthMode.INSTALLATION_APP);

            int result = service.backfillCommits(target, repo, 100L);

            assertThat(result).isEqualTo(0);
            verify(gitRepositoryManager).ensureRepository(eq(KEY), eq("https://github.com/owner/repo.git"), any());
        }

        @Test
        void shouldPropagateAnUnreadableHistoryWalk() {
            stubWalkableRepository();
            doThrow(new GitRepositoryManager.GitOperationException("History walk failed", new RuntimeException()))
                    .when(gitRepositoryManager)
                    .forEachMissingCommit(eq(KEY), any(), any());
            Repository repo = createMockRepository(1L, "owner/repo", "main");
            SyncTarget target = createSyncTarget(AuthMode.INSTALLATION_APP);

            assertThatThrownBy(() -> service.backfillCommits(target, repo, 100L))
                    .isInstanceOf(GitRepositoryManager.GitOperationException.class)
                    .hasMessage("History walk failed");
        }
    }

    @Test
    void shouldCountOnlyCapturedCommitsAndContinueTheWalkWhenOneFailsToPersist() {
        stubWalkableRepository();
        when(persister.persist(any(), any(), any())).thenAnswer(invocation -> switch (invocation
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

        assertThatThrownBy(() -> service.backfillCommits(createSyncTarget(AuthMode.PERSONAL_ACCESS_TOKEN), repo, 100L))
                .isInstanceOf(IllegalStateException.class);
        for (CommitDetails commit : commits) verify(persister).persist(eq(commit), eq(repo), any());
    }

    @Test
    void shouldAskTheRepositoryWhichShasAreCapturedWhenWalking() {
        stubWalkableRepository();
        when(persister.persist(any(), any(), any())).thenReturn(Outcome.CAPTURED);
        stubCommits(List.of(createCommitInfo("first", "Commit"), createCommitInfo("second", "Commit")));

        service.backfillCommits(
                createSyncTarget(AuthMode.PERSONAL_ACCESS_TOKEN), createMockRepository(1L, "owner/repo", "main"), 100L);

        verify(commitRepository).findGitDetailsCapturedShas(1L, List.of("first", "second"));
    }

    @Test
    void shouldHandAGraphqlSyncOriginToThePersisterWhenWalking() {
        stubWalkableRepository();
        var grant = new SourceGrant(100L, new ConnectionGrant(5L, IntegrationKind.GITHUB, 2L, 3L));
        when(sourceWrites.begin(100L, IntegrationKind.GITHUB)).thenReturn(grant);
        when(persister.persist(any(), any(), any())).thenReturn(Outcome.CAPTURED);
        when(authorResolver.resolveByEmail("author@test.com", 1L, IdentityProviderType.GITHUB))
                .thenReturn(10L);
        when(authorResolver.resolveByEmail("nobody@test.com", 1L, IdentityProviderType.GITHUB))
                .thenReturn(null);
        CommitDetails commitInfo = createCommitInfo("commit1", "Commit");
        stubCommits(List.of(commitInfo));
        Repository repo = createMockRepository(1L, "owner/repo", "main");

        int result = service.backfillCommits(createSyncTarget(AuthMode.PERSONAL_ACCESS_TOKEN), repo, 100L);

        assertThat(result).isEqualTo(1);
        ArgumentCaptor<CommitDetailsPersister.Origin> origin =
                ArgumentCaptor.forClass(CommitDetailsPersister.Origin.class);
        verify(persister).persist(eq(commitInfo), eq(repo), origin.capture());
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

        int result = service.backfillCommits(
                createSyncTarget(AuthMode.INSTALLATION_APP), createMockRepository(1L, "owner/repo", "main"), 100L);

        assertThat(result).isEqualTo(0);
        verify(persister, never()).persist(any(), any(), any());
    }

    @Nested
    class Authentication {

        @Test
        void shouldUseInstallationTokenForGitHubApp() {
            stubWalkableRepository();
            when(tokenProvider.isAppConfigured()).thenReturn(true);
            when(tokenProvider.installationToken(42L)).thenReturn("ghs_install_token");
            stubCommits(List.of());

            Repository repo = createMockRepository(1L, "owner/repo", "main");
            SyncTarget target = createSyncTarget(AuthMode.INSTALLATION_APP);

            service.backfillCommits(target, repo, 100L);

            verify(gitRepositoryManager)
                    .ensureRepository(KEY, "https://github.com/owner/repo.git", "ghs_install_token");
        }

        @Test
        void shouldUsePATForPersonalAccessTokenAuth() {
            stubWalkableRepository();
            stubCommits(List.of());

            Repository repo = createMockRepository(1L, "owner/repo", "main");
            SyncTarget target = createSyncTarget(AuthMode.PERSONAL_ACCESS_TOKEN);

            service.backfillCommits(target, repo, 100L);

            verify(gitRepositoryManager).ensureRepository(KEY, "https://github.com/owner/repo.git", "ghp_test_token");
        }
    }

    @Nested
    class ErrorHandling {

        @Test
        void shouldPropagateGitOperationException() {
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            doThrow(new GitRepositoryManager.GitOperationException("Clone failed", new RuntimeException()))
                    .when(gitRepositoryManager)
                    .ensureRepository(any(RepositoryKey.class), anyString(), any());

            Repository repo = createMockRepository(1L, "owner/repo", "main");
            SyncTarget target = createSyncTarget(AuthMode.INSTALLATION_APP);

            assertThatThrownBy(() -> service.backfillCommits(target, repo, 100L))
                    .isInstanceOf(GitRepositoryManager.GitOperationException.class);
        }

        @Test
        void shouldPropagateUnexpectedException() {
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            doThrow(new RuntimeException("Unexpected error"))
                    .when(gitRepositoryManager)
                    .ensureRepository(any(RepositoryKey.class), anyString(), any());

            Repository repo = createMockRepository(1L, "owner/repo", "main");
            SyncTarget target = createSyncTarget(AuthMode.INSTALLATION_APP);

            assertThatThrownBy(() -> service.backfillCommits(target, repo, 100L))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessage("Unexpected error");
        }

        @Test
        void shouldFailWhenTokenServiceFails() {
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            when(tokenProvider.isAppConfigured()).thenReturn(true);
            when(tokenProvider.installationToken(42L)).thenThrow(new RuntimeException("Token error"));

            Repository repo = createMockRepository(1L, "owner/repo", "main");
            SyncTarget target = createSyncTarget(AuthMode.INSTALLATION_APP);

            assertThatThrownBy(() -> service.backfillCommits(target, repo, 100L))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessage("Token error");
        }
    }
}
