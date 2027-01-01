package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubStoredWorkFixtures.holds;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubStoredWorkFixtures.over;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.context.integrations.git.access.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitCredential;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitRefusal;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitCredentials;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitFetchFailures;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.MergeCommand.FastForwardMode;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.ObjectMapper;

class ReviewRepositoryPreparerTest extends BaseUnitTest {
    private static final String CLONE_URL = "https://scm.example/owner/repo.git";
    private static final GitCredential CREDENTIAL = GitCredentialFixtures.NOTHING;

    private final GitRepositoryManager git = mock(GitRepositoryManager.class);
    private final PullRequestRepository pullRequests = mock(PullRequestRepository.class);
    private final RepositoryRepository repositories = mock(RepositoryRepository.class);
    private final ActiveConnections connections = mock(ActiveConnections.class, CALLS_REAL_METHODS);
    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final GitCredentials credentials = mock(GitCredentials.class);
    private final StoredWorkReader stored = over(pullRequests, repositories);
    private ScmCaptureFixtures.Work context;
    private ReviewRepositoryPreparer preparer;

    @BeforeEach
    void setupPinnedWork() {
        context = ScmCaptureFixtures.context(
                new ObjectMapper()
                        .createObjectNode()
                        .put("pull_request_id", 3)
                        .put("repository_id", 2)
                        .put("repository_full_name", "owner/repo")
                        .put("commit_sha", "a".repeat(40))
                        .put("base_ref_oid", "b".repeat(40)),
                1L,
                false);
        holds(pullRequests, 3L, pull("owner/repo"));
        when(repositories.isConnected(1L, ScmCaptureFixtures.CONNECTION_ID, 2L, false))
                .thenReturn(true);
        when(connections.findActive(1L, ScmCaptureFixtures.CONNECTION_ID))
                .thenReturn(Optional.of(gitHubToken(ScmCaptureFixtures.CONNECTION_ID, "https://scm.example")));
        when(credentials.find(1L, ScmCaptureFixtures.CONNECTION_ID, IntegrationKind.GITHUB, CLONE_URL))
                .thenReturn(Optional.of(CREDENTIAL));
        when(providers.findById(4L))
                .thenReturn(Optional.of(
                        new IdentityProviderLookup.Provider(4L, IdentityProviderType.GITHUB, "https://scm.example")));
        preparer = new GitReviewRepository(git, stored, connections, credentials, providers);
    }

    @TempDir
    Path root;

    @Test
    void shouldUseTheForkPointWhenTheTargetAdvanced() throws Exception {
        try (Git mirror = mirror()) {
            var base = commit(mirror, "reviewed.txt", "before");
            var head = commit(mirror, "reviewed.txt", "after");
            mirror.checkout().setName(base.name()).call();
            var target = commit(mirror, "target-only.txt", "other work");
            assertThat(baseOf(target, head)).isEqualTo(base.name());
        }
    }

    @Test
    void shouldExcludeTargetChangesWhenAMergeCommitIntegratedTheHead() throws Exception {
        try (Git mirror = mirror()) {
            var fork = commit(mirror, "reviewed.txt", "before");
            var head = commit(mirror, "reviewed.txt", "after");
            mirror.checkout()
                    .setName("target")
                    .setCreateBranch(true)
                    .setStartPoint(fork)
                    .call();
            commit(mirror, "target-only.txt", "other work");
            var merge = mirror.merge()
                    .include(head)
                    .setFastForward(FastForwardMode.NO_FF)
                    .setMessage("Merge pull request")
                    .call();
            var target = mirror.log()
                    .add(merge.getNewHead())
                    .setMaxCount(1)
                    .call()
                    .iterator()
                    .next();
            assertThat(baseOf(target, head)).isEqualTo(fork.name());
        }
    }

    @Test
    void shouldExcludeChangesFromTheTargetThatTheHeadMerged() throws Exception {
        try (Git mirror = mirror()) {
            var fork = commit(mirror, "reviewed.txt", "before");
            var branch = mirror.getRepository().getBranch();
            commit(mirror, "reviewed.txt", "after");
            mirror.checkout()
                    .setName("target")
                    .setCreateBranch(true)
                    .setStartPoint(fork)
                    .call();
            var target = commit(mirror, "target-only.txt", "other work");
            mirror.checkout().setName(branch).call();
            var merged =
                    mirror.merge().include(target).setMessage("Merge target").call();
            var head = mirror.log()
                    .add(merged.getNewHead())
                    .setMaxCount(1)
                    .call()
                    .iterator()
                    .next();
            assertThat(baseOf(target, head)).isEqualTo(target.name());
        }
    }

    @Test
    void shouldLeaveTheDiffUnavailableWhenTheTargetFastForwardedPastTheHead() throws Exception {
        try (Git mirror = mirror()) {
            commit(mirror, "reviewed.txt", "before");
            var head = commit(mirror, "reviewed.txt", "after");
            var target = commit(mirror, "target-only.txt", "target advanced");
            assertThatThrownBy(() -> baseOf(target, head)).isInstanceOf(ItemCaptureException.class);
        }
    }

    @Test
    void shouldSelectAnEmptyRangeWhenTheHeadIsTheTarget() throws Exception {
        try (Git mirror = mirror()) {
            var head = commit(mirror, "reviewed.txt", "before");
            assertThat(baseOf(head, head)).isEqualTo(head.name());
        }
    }

    private String baseOf(RevCommit target, RevCommit head) {
        var manager = new GitRepositoryManager(
                new GitRepositoryProperties(true, 1, 1024 * 1024, 1L << 40),
                new GitRepositoryLockManager(),
                new FabricLayout(root.toString()),
                GitTransportFixtures.guarded(),
                new SimpleMeterRegistry());
        var realPreparer = new GitReviewRepository(manager, stored, connections, credentials, providers);
        var pin = ScmCaptureFixtures.context(
                new ObjectMapper()
                        .createObjectNode()
                        .put("pull_request_id", 3)
                        .put("repository_id", 2)
                        .put("repository_full_name", "owner/repo")
                        .put("commit_sha", head.name())
                        .put("base_ref_oid", target.name()),
                1L,
                false);
        return realPreparer
                .prepareNow(realPreparer.remote(pin.pinned(), pin.work()))
                .base();
    }

    private static PullRequest pull(String path) {
        var repository = new Repository();
        repository.setId(2L);
        repository.setServerId(4L);
        repository.setNameWithOwner(path);
        var pull = new PullRequest();
        pull.setId(3L);
        pull.setServerId(4L);
        pull.setRepository(repository);
        return pull;
    }

    private Git mirror() throws Exception {
        var mirror = Git.init()
                .setDirectory(root.resolve("checkout").toFile())
                .setGitDir(root.resolve("mirrors/1/2.git").toFile())
                .call();
        GitTestFixtures.disableSigning(mirror.getRepository());
        var config = mirror.getRepository().getConfig();
        config.setString("user", null, "name", "Test");
        config.setString("user", null, "email", "test@example.test");
        config.save();
        return mirror;
    }

    private RevCommit commit(Git mirror, String path, String content) throws Exception {
        Files.writeString(mirror.getRepository().getWorkTree().toPath().resolve(path), content + "\n");
        mirror.add().addFilepattern(path).call();
        return mirror.commit()
                .setSign(false)
                .setMessage(content)
                .setAuthor("Test", "test@example.test")
                .call();
    }

    @Test
    void shouldFetchTheReviewRefOfAHeadThatNoBranchReaches() {
        var remote = preparer.remote(context.pinned(), context.work());
        when(credentials.reviewHead(IntegrationKind.GITHUB, 1)).thenReturn(Optional.of("refs/pull/1/head"));

        preparer.fetch(remote);

        verify(git).ensureRepository(remote.key(), CLONE_URL, CREDENTIAL);
        verify(git).fetchRemoteCommit(remote.key(), CLONE_URL, "refs/pull/1/head", "a".repeat(40), CREDENTIAL);
    }

    /** "Not ready" runs the review again. A failed fetch would end it without the repository. */
    @Test
    void shouldCallTheSourceNotReadyWhenTheProviderGivesNoTokenNow() {
        var remote = preparer.remote(context.pinned(), context.work());
        var outage = GitFetchFailures.outage();
        when(credentials.find(1L, ScmCaptureFixtures.CONNECTION_ID, IntegrationKind.GITHUB, CLONE_URL))
                .thenThrow(outage);

        assertThatThrownBy(() -> preparer.fetch(remote))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.SOURCE_NOT_READY))
                .hasCause(outage);
    }

    /** The mirror and the review ref are two fetches, and the provider can refuse either. */
    @ParameterizedTest
    @CsvSource({"false, true", "false, false", "true, true", "true, false"})
    void shouldCallTheSourceNotReadyOnlyDuringASuspensionWhenAFetchFails(boolean reviewRef, boolean suspended) {
        var remote = preparer.remote(context.pinned(), context.work());
        if (suspended)
            when(connections.findActive(1L, ScmCaptureFixtures.CONNECTION_ID))
                    .thenReturn(Optional.of(gitHubApp(
                            ScmCaptureFixtures.CONNECTION_ID, 22L, ConnectionProblemType.PROVIDER_SUSPENDED)));
        var refused = GitFetchFailures.refused(GitRefusal.Reason.UNKNOWN);
        if (reviewRef) {
            when(credentials.reviewHead(IntegrationKind.GITHUB, 1)).thenReturn(Optional.of("refs/pull/1/head"));
            doThrow(refused)
                    .when(git)
                    .fetchRemoteCommit(remote.key(), CLONE_URL, "refs/pull/1/head", "a".repeat(40), CREDENTIAL);
        } else doThrow(refused).when(git).ensureRepository(remote.key(), CLONE_URL, CREDENTIAL);

        var failure = catchThrowable(() -> preparer.fetch(remote));

        if (suspended)
            assertThat(failure)
                    .hasCause(refused)
                    .asInstanceOf(InstanceOfAssertFactories.type(ItemCaptureException.class))
                    .extracting(ItemCaptureException::code)
                    .isEqualTo(ItemCaptureCode.SOURCE_NOT_READY);
        else assertThat(failure).isSameAs(refused);
    }

    @Test
    void shouldRefuseAMissingProviderBeforeFetchingTheMirror() {
        when(providers.findById(4L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> preparer.remote(context.pinned(), context.work()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
    }

    @Test
    void shouldRefuseWorkOutsideWorkspaceMonitors() {
        when(repositories.isConnected(1L, ScmCaptureFixtures.CONNECTION_ID, 2L, false))
                .thenReturn(false);
        assertThatThrownBy(() -> preparer.remote(context.pinned(), context.work()))
                .isInstanceOf(ItemCaptureException.class)
                .hasMessageContaining("does not monitor");
    }

    @Test
    void shouldRefuseAPinFromAnotherConnection() {
        assertRefused(
                new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, ScmCaptureFixtures.CONNECTION_ID + 1));
    }

    @Test
    void shouldRefuseAPinFromAnotherWorkspace() {
        assertRefused(new WorkspaceConnectionRef(IntegrationKind.GITHUB, 2L, null, ScmCaptureFixtures.CONNECTION_ID));
    }

    private void assertRefused(WorkspaceConnectionRef integration) {
        var pin = context.pinned();
        var other = new ItemSnapshot(pin.item(), pin.version(), integration, pin.state(), pin.roles(), pin.label());
        assertThatThrownBy(() -> preparer.remote(other, context.work()))
                .isInstanceOf(ItemCaptureException.class)
                .hasMessage("SCM connection changed");
    }

    @Test
    void shouldRefuseCredentialsForAnotherOrigin() {
        when(connections.findActive(1L, ScmCaptureFixtures.CONNECTION_ID))
                .thenReturn(Optional.of(gitHubToken(ScmCaptureFixtures.CONNECTION_ID, "https://other.example")));
        assertThatThrownBy(() -> preparer.remote(context.pinned(), context.work()))
                .isInstanceOf(ItemCaptureException.class)
                .hasMessageContaining("another provider instance");
    }

    /** A repository that Hephaestus stored with a path that is no provider path is invalid: no retry repairs it. */
    @Test
    void shouldRefuseARepositoryWithAnInvalidProviderPathAsAnInvalidStoredRecord() {
        holds(pullRequests, 3L, pull("owner/../repo"));
        var invalid = ScmCaptureFixtures.context(
                new ObjectMapper()
                        .createObjectNode()
                        .put("pull_request_id", 3)
                        .put("repository_id", 2)
                        .put("repository_full_name", "owner/../repo")
                        .put("commit_sha", "a".repeat(40))
                        .put("base_ref_oid", "b".repeat(40)),
                1L,
                false);

        assertThatThrownBy(() -> preparer.remote(invalid.pinned(), invalid.work()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
    }

    @Test
    void shouldRefuseUnavailablePinnedBaseWithoutMovingIt() {
        when(git.isRepositoryCloned(any())).thenReturn(true);
        when(git.commitExists(any(), anyString())).thenReturn(true);
        when(git.commitExists(any(), eq("b".repeat(40)))).thenReturn(false);
        assertThat(preparer.inMirror(preparer.remote(context.pinned(), context.work())))
                .isEmpty();
    }

    @Test
    void shouldRefuseThePinnedRangeWhenTheMirrorIsNotOnThisServer() {
        when(git.isRepositoryCloned(any())).thenReturn(false);

        assertThat(preparer.inMirror(preparer.remote(context.pinned(), context.work())))
                .isEmpty();
        verify(git, never()).commitExists(any(), anyString());
    }
}
