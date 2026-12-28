package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredential;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialFixtures;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CheckoutKey;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitFetchFailures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** A captured checkout built again on another server: from its own mirror, verified, or refused with a reason. */
@Tag("unit")
class ScmCapturedCheckoutsTest {
    private static final long WORKSPACE = 7L;
    private static final RepositoryKey KEY = new RepositoryKey(WORKSPACE, 11L);

    @TempDir
    Path temporary;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ReviewRepositoryPreparer preparer = mock(ReviewRepositoryPreparer.class);
    private final GitCredentials credentials = mock(GitCredentials.class);
    private GitRepositoryManager git;
    private GitTreeSnapshots snapshots;
    private Path upstream;
    private String head;
    private String tree;

    @BeforeEach
    void setUp() throws Exception {
        // Where the clone URL of `owner/repo` on the server `srv` points.
        upstream = Files.createDirectories(temporary.resolve("srv/owner/repo.git"));
        try (Git repository = Git.init()
                .setInitialBranch("main")
                .setDirectory(upstream.toFile())
                .call()) {
            GitTestFixtures.disableSigning(repository.getRepository());
            Files.writeString(upstream.resolve("App.java"), "class App {}\n");
            repository.add().addFilepattern(".").call();
            head = repository
                    .commit()
                    .setSign(false)
                    .setMessage("Initial commit")
                    .setAuthor("Test", "test@example.com")
                    .setCommitter("Test", "test@example.com")
                    .call()
                    .name();
            tree = repository
                    .getRepository()
                    .parseCommit(repository.getRepository().resolve(head))
                    .getTree()
                    .name();
        }
        var properties = new GitRepositoryProperties(true, 2, 1L << 30, 1L << 40);
        var locks = new GitRepositoryLockManager();
        var layout = new FabricLayout(temporary.resolve("fabric").toString());
        var transports = GitTransportFixtures.guarded();
        git = new GitRepositoryManager(properties, locks, layout, transports, new SimpleMeterRegistry());
        snapshots = new GitTreeSnapshots(git, properties, locks, layout, transports, GitTransportFixtures.copyFence());
        when(preparer.permittedRepositories(WORKSPACE)).thenReturn(Optional.empty());
    }

    @Test
    void shouldCopyTheCheckoutFromThisServersMirrorAndThenFromItsCache() {
        git.ensureRepository(KEY, upstream.toUri().toString(), null);
        var checkouts = new ScmCapturedCheckouts(git, snapshots, preparer, credentials, meters);
        var key = new CheckoutKey(KEY.repositoryId(), head, tree, null, null);

        checkouts.copy(WORKSPACE, key, temporary.resolve("first"), copy -> true);
        checkouts.copy(WORKSPACE, key, temporary.resolve("second"), copy -> true);

        assertThat(temporary.resolve("second/App.java")).hasContent("class App {}");
        assertThat(count("rebuilt")).isEqualTo(1);
        assertThat(count("hit")).isEqualTo(1);
    }

    @Test
    void shouldRebuildThePinnedBaseEvenWhenItIsOutsideTheHeadsHistory() throws Exception {
        String base;
        try (Git repository = Git.open(upstream.toFile())) {
            repository.checkout().setName("target").setCreateBranch(true).call();
            base = repository
                    .commit()
                    .setSign(false)
                    .setAllowEmpty(true)
                    .setMessage("Advance target after the head")
                    .setAuthor("Test", "test@example.com")
                    .setCommitter("Test", "test@example.com")
                    .call()
                    .name();
        }
        git.ensureRepository(KEY, upstream.toUri().toString(), null);
        var checkouts = new ScmCapturedCheckouts(git, snapshots, preparer, credentials, meters);
        Path target = temporary.resolve("review");
        var mapper = new JsonMapper();
        var legacy = mapper.createObjectNode()
                .put("repositoryId", KEY.repositoryId())
                .put("commit", head)
                .put("tree", tree);
        checkouts.copy(
                WORKSPACE, mapper.treeToValue(legacy, CheckoutKey.class), temporary.resolve("older"), copy -> true);
        var key = new CheckoutKey(KEY.repositoryId(), head, tree, null, null, base);
        checkouts.copy(WORKSPACE, mapper.treeToValue(mapper.valueToTree(key), CheckoutKey.class), target, copy -> true);
        try (Git rebuilt = Git.open(target.toFile())) {
            assertThat(rebuilt.getRepository().resolve(base + "^{commit}")).isNotNull();
        }
    }

    @Test
    void shouldRefuseACopyThatTheCallersDigestCheckRejectsAndLeaveNoCopy() {
        git.ensureRepository(KEY, upstream.toUri().toString(), null);
        var checkouts = new ScmCapturedCheckouts(git, snapshots, preparer, credentials, meters);
        Path target = temporary.resolve("copy");

        assertThatThrownBy(() -> checkouts.copy(
                        WORKSPACE, new CheckoutKey(KEY.repositoryId(), head, tree, null, null), target, copy -> false))
                .isInstanceOfSatisfying(
                        CheckoutUnverifiedException.class,
                        unverified ->
                                assertThat(unverified.reason()).isEqualTo(CheckoutUnverifiedException.Reason.MISMATCH));
        assertThat(target).doesNotExist();
        assertThat(count("mismatch")).isEqualTo(1);
    }

    @Test
    void shouldRefuseARecordedTreeThatTheCommitDoesNotHave() {
        git.ensureRepository(KEY, upstream.toUri().toString(), null);
        var checkouts = new ScmCapturedCheckouts(git, snapshots, preparer, credentials, meters);

        assertThatThrownBy(() -> checkouts.copy(
                        WORKSPACE,
                        new CheckoutKey(KEY.repositoryId(), head, "c".repeat(40), null, null),
                        temporary.resolve("copy"),
                        copy -> true))
                .isInstanceOfSatisfying(
                        CheckoutUnverifiedException.class,
                        unverified ->
                                assertThat(unverified.reason()).isEqualTo(CheckoutUnverifiedException.Reason.MISMATCH));
    }

    @Test
    void shouldNotFetchForARepositoryThatTheWorkspaceNoLongerMonitors() {
        permit(12L);

        assertUnavailable("The workspace no longer monitors the repository");
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldNotFetchWhenTheConnectedServerChangedAfterTheRepositoryWasPermitted() {
        permit(KEY.repositoryId());
        when(credentials.find(eq(WORKSPACE), eq(IntegrationKind.GITHUB), anyString()))
                .thenReturn(Optional.empty());

        assertUnavailable("SCM credentials are unavailable");
    }

    @Test
    void shouldCallTheFetchFailedWhenTheProviderGivesNoTokenNow() {
        when(credentials.find(eq(WORKSPACE), eq(IntegrationKind.GITHUB), anyString()))
                .thenThrow(GitFetchFailures.outage());
        permit(KEY.repositoryId());
        var checkouts = new ScmCapturedCheckouts(git, snapshots, preparer, credentials, meters);

        assertThatThrownBy(() -> checkouts.copy(
                        WORKSPACE,
                        new CheckoutKey(KEY.repositoryId(), head, tree, null, null),
                        temporary.resolve("copy"),
                        copy -> true))
                .isInstanceOfSatisfying(
                        CheckoutUnverifiedException.class,
                        unverified -> assertThat(unverified.reason())
                                .isEqualTo(CheckoutUnverifiedException.Reason.FETCH_FAILED));
    }

    private void permit(long repositoryId) {
        var permitted = new ReviewRepositoryPreparer.PermittedRepositories(
                IntegrationKind.GITHUB,
                temporary.resolve("srv").toUri().toString(),
                List.of(new ReviewRepositoryPreparer.CheckoutRepository(repositoryId, "owner/repo", null)));
        when(preparer.permittedRepositories(WORKSPACE)).thenReturn(Optional.of(permitted));
    }

    private void assertUnavailable(String message) {
        var checkouts = new ScmCapturedCheckouts(git, snapshots, preparer, credentials, meters);

        assertThatThrownBy(() -> checkouts.copy(
                        WORKSPACE,
                        new CheckoutKey(KEY.repositoryId(), head, tree, null, null),
                        temporary.resolve("copy"),
                        copy -> true))
                .isInstanceOfSatisfying(
                        CheckoutUnverifiedException.class,
                        unverified -> assertThat(unverified.reason())
                                .isEqualTo(CheckoutUnverifiedException.Reason.UNAVAILABLE))
                .hasMessage(message);
        assertThat(git.isRepositoryCloned(KEY)).isFalse();
        assertThat(count("unavailable")).isEqualTo(1);
    }

    @Test
    void shouldFetchTheMirrorAgainWhenAnEvictionTakesItBetweenTheCheckAndTheCopy() {
        git.ensureRepository(KEY, upstream.toUri().toString(), null);
        var evicting = spy(snapshots);
        doThrow(new GitRepositoryManager.MirrorUnavailableException())
                .doCallRealMethod()
                .when(evicting)
                .copyCheckout(any(), any(), any(), isNull(), isNull(), any());
        var repository = new ReviewRepositoryPreparer.CheckoutRepository(KEY.repositoryId(), "owner/repo", null);
        GitCredential nothing = GitCredentialFixtures.NOTHING;
        when(credentials.find(eq(WORKSPACE), eq(IntegrationKind.GITHUB), anyString()))
                .thenReturn(Optional.of(nothing));
        var permitted = new ReviewRepositoryPreparer.PermittedRepositories(
                IntegrationKind.GITHUB, temporary.resolve("srv").toUri().toString(), List.of(repository));
        when(preparer.permittedRepositories(WORKSPACE)).thenReturn(Optional.of(permitted));
        var checkouts = new ScmCapturedCheckouts(git, evicting, preparer, credentials, meters);

        checkouts.copy(
                WORKSPACE,
                new CheckoutKey(KEY.repositoryId(), head, tree, null, null),
                temporary.resolve("copy"),
                copy -> true);

        assertThat(temporary.resolve("copy/App.java")).hasContent("class App {}");
        assertThat(count("fetch_failed"))
                .as("an eviction under disk pressure is no capture failure")
                .isZero();
    }

    private double count(String outcome) {
        var counter = meters.find(ScmMetrics.EVIDENCE_CHECKOUT_COPIES)
                .tag("outcome", outcome)
                .counter();
        return counter == null ? 0 : counter.count();
    }
}
