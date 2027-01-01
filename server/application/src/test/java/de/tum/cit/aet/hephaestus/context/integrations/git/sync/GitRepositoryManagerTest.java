package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitFileChange.ChangeType;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitCommitAuthors;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitDiff;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitHistory;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager.CommitSignature;
import de.tum.cit.aet.hephaestus.context.sync.inbox.RejectedInboxWrite;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GitTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Stream;
import org.assertj.core.groups.Tuple;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.JGitInternalException;
import org.eclipse.jgit.internal.storage.file.GC;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.TreeFormatter;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.util.SystemReader;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

@Isolated("JGit's GC executor and inherited configuration are process-wide")
@Execution(ExecutionMode.SAME_THREAD)
class GitRepositoryManagerTest extends BaseUnitTest {
    private static final long LIMIT = 8L * 1024 * 1024 * 1024;
    private static final RepositoryKey KEY = new RepositoryKey(100L, 1L);

    @TempDir
    private Path temporary;

    private GitRepositoryManager manager;
    private GitTreeSnapshots snapshots;
    private GitMirrorRetention retention;
    private Path source;
    private Path fabric;

    @BeforeEach
    void setUp() throws Exception {
        source = Files.createDirectory(temporary.resolve("source"));
        fabric = temporary.resolve("fabric");
        var mirrors = mirrors(true, LIMIT, fabric);
        manager = mirrors.manager();
        snapshots = mirrors.snapshots();
        retention = mirrors.retention();
    }

    /** A manager with the snapshots and the mirror inventory that share its lock and its root. */
    private record Mirrors(GitRepositoryManager manager, GitTreeSnapshots snapshots, GitMirrorRetention retention) {}

    private static Mirrors mirrors(boolean enabled, long maxSnapshotBytes, Path root) {
        var properties = new GitRepositoryProperties(enabled, 2, maxSnapshotBytes, 1L << 40);
        var locks = new GitRepositoryLockManager();
        var layout = new FabricLayout(root.toString());
        var transports = GitTransportFixtures.guarded();
        var manager = new GitRepositoryManager(properties, locks, layout, transports, new SimpleMeterRegistry());
        return new Mirrors(
                manager,
                new GitTreeSnapshots(manager, properties, locks, layout, transports, GitTransportFixtures.copyFence()),
                new GitMirrorRetention(
                        manager,
                        locks,
                        layout,
                        mock(RepositoryMonitors.class),
                        mock(ScmItemQueryRepository.class),
                        properties,
                        new SimpleMeterRegistry()));
    }

    @Test
    void shouldBuildACapturedCheckoutOnceFromTheCommitAloneAndKeepItWithTheMirror() throws Exception {
        try (Git git = repository()) {
            String head = Objects.requireNonNull(git.getRepository().resolve(Constants.HEAD))
                    .name();
            git.branchCreate().setName("other-work").setStartPoint(head).call();
            prepare();
            String tree;
            try (var captured = snapshots.readTreeSnapshot(KEY, head, head)) {
                tree = captured.treeSha();
            }

            Path first = temporary.resolve("first-copy");
            assertThat(snapshots.copyCheckout(KEY, head, tree, first)).isTrue();
            Path second = temporary.resolve("second-copy");
            assertThat(snapshots.copyCheckout(KEY, head, tree, second))
                    .as("the second copy comes from the cache")
                    .isFalse();

            assertThat(cachedCheckouts())
                    .hasSize(1)
                    .noneMatch(path -> path.getFileName().toString().startsWith(".preparing-"));
            assertThat(Files.readString(second.resolve("README.md"))).isEqualTo("Repository\n");
            assertThat(Files.readString(second.resolve(".git/HEAD")).trim()).isEqualTo(head);
            assertThat(second.resolve(".git/" + GitRepositoryManager.CAPTURED_REFS))
                    .as("the recorded refs are restored from the capture, never invented")
                    .doesNotExist();
            try (var copy = Git.open(second.toFile())) {
                assertThat(copy.getRepository().getRefDatabase().getRefs())
                        .as("the commit's history only: no branch or tag of the mirror")
                        .extracting(Ref::getName)
                        .containsExactly(Constants.HEAD);
            }
            assertThat(retention.mirrorBytes(KEY)).isGreaterThan(Files.size(second.resolve("README.md")));

            assertThat(retention.deleteUnretainedRepository(KEY, Duration.ofSeconds(1), () -> false))
                    .isTrue();
            prepare();
            assertThat(snapshots.copyCheckout(KEY, head, tree, temporary.resolve("third-copy")))
                    .as("the cache went with the mirror")
                    .isTrue();
        }
    }

    @Test
    void shouldNameAMissingMirrorSoThatTheCallerCanFetchItAgain() {
        assertThatThrownBy(() -> snapshots.copyCheckout(KEY, "a".repeat(40), "b".repeat(40), temporary.resolve("c")))
                .isInstanceOf(GitRepositoryManager.MirrorUnavailableException.class);
    }

    @Test
    void shouldClassifyRuntimeCacheBuildFailuresAndRemoveTheirStagingDirectory() throws Exception {
        try (Git git = repository()) {
            String head = Objects.requireNonNull(git.getRepository().resolve(Constants.HEAD))
                    .name();
            String tree = Objects.requireNonNull(git.getRepository().resolve(head + "^{tree}"))
                    .name();
            prepare();
            var unavailable = mockStatic(Git.class, invocation -> {
                if (invocation.getMethod().getName().equals("init"))
                    throw new JGitInternalException("Snapshot initialization failed");
                return invocation.callRealMethod();
            });
            try (unavailable) {
                assertThatThrownBy(() -> snapshots.copyCheckout(KEY, head, tree, temporary.resolve("failed-copy")))
                        .isInstanceOf(GitRepositoryManager.GitOperationException.class)
                        .hasCauseInstanceOf(JGitInternalException.class);
            }
            assertThat(cachedCheckouts()).isEmpty();
            assertThat(temporary.resolve("failed-copy")).doesNotExist();
            assertThat(source.resolve("README.md")).hasContent("Repository\n");
        }
    }

    @Test
    void shouldRefuseACapturedCheckoutWhoseCommitHasAnotherTree() throws Exception {
        try (Git git = repository()) {
            String head = Objects.requireNonNull(git.getRepository().resolve(Constants.HEAD))
                    .name();
            prepare();
            Path target = temporary.resolve("copy");

            assertThatThrownBy(() -> snapshots.copyCheckout(KEY, head, "b".repeat(40), target))
                    .isInstanceOf(GitRepositoryManager.TreeMismatchException.class);
            assertThat(target).doesNotExist();
            assertThat(cachedCheckouts()).isEmpty();
        }
    }

    @Test
    void shouldNotReadRepositoryWhenDisabled() {
        var disabled = mirrors(false, LIMIT, fabric).manager();
        assertThat(disabled.isEnabled()).isFalse();
        assertThat(disabled.isRepositoryCloned(KEY)).isFalse();
        assertThat(disabled.commitExists(KEY, "a".repeat(40))).isFalse();
        assertThat(disabled.resolveBranchHead(KEY, "main")).isNull();
        List<CommitDetails> commits = new ArrayList<>();
        disabled.forEachCommitInRange(KEY, null, "a".repeat(40), shas -> Set.of(), commits::add);
        assertThat(commits).isEmpty();
        assertThatThrownBy(() -> disabled.ensureRepository(KEY, source.toUri().toString(), null))
                .isInstanceOf(IllegalStateException.class);
    }

    /** A fetch that brings nothing changes no file, and only the mirror's own time tells eviction it is in use. */
    @Test
    void shouldCountAFetchThatBringsNothingAsUse() throws Exception {
        var other = new RepositoryKey(100L, 2L);
        repository().close();
        prepare();
        manager.ensureRepository(other, source.toUri().toString(), null);
        for (var repository : List.of(KEY, other)) {
            var mirror = fabric.resolve("mirrors/100/" + repository.repositoryId() + ".git");
            // JGit's automatic GC changes the time of the mirror too: it creates this file and deletes it later.
            try (Git git = Git.open(mirror.toFile())) {
                var config = git.getRepository().getConfig();
                config.setBoolean("fetch", null, "autogc", false);
                config.save();
            }
            await().until(() -> Files.notExists(mirror.resolve("gc.log.lock")));
            Files.setLastModifiedTime(mirror, FileTime.fromMillis(repository.equals(KEY) ? 1000 : 2000));
        }

        manager.ensureRepository(KEY, source.toUri().toString(), null);

        assertThat(retention.localRepositoriesLeastRecentlyUsedFirst()).containsExactly(other, KEY);
    }

    @Test
    void shouldDistinguishDivergenceFromMissingAndShallowHistoryWithoutFetching() throws Exception {
        var authors = mock(GitCommitAuthors.class);
        var history = new GitHistory(manager, authors);
        try (Git git = repository()) {
            String base = head(git);
            String next = commit(git, "Subject\nSecond line");
            assertThat(history.commit(KEY, base)).isNull();
            prepare();
            String upstream = commit(git, "Not fetched");
            assertThat(history.reachable(KEY, upstream, "main")).isNull();
            assertThat(history.reachable(KEY, base, "main")).isTrue();
            assertThat(history.reachable(KEY, base, "main~1")).isNull();
            assertThat(history.reachable(KEY, base, "missing")).isNull();
            assertThat(history.reachable(KEY, next, "main")).isTrue();
            assertThat(history.commit(KEY, next)).isNull();
            when(authors.readable(KEY, List.of(next))).thenReturn(true);
            var entry = Objects.requireNonNull(history.commit(KEY, next));
            assertThat(entry.headline()).isEqualTo("Subject");
            assertThat(entry.parentShas()).containsExactly(base);
            git.checkout()
                    .setCreateBranch(true)
                    .setName("other")
                    .setStartPoint(base)
                    .call();
            String sibling = commit(git, "Other");
            prepare();
            assertThat(history.reachable(KEY, sibling, "main")).isFalse();
            Files.writeString(manager.mirror(KEY).resolve("shallow"), next + "\n");
            assertThat(history.reachable(KEY, sibling, "main")).isNull();
            assertThat(history.commit(KEY, next)).isNull();
        }
    }

    @Test
    void shouldRequireTheStoredActorsOfEveryBlamedLineAndReturnNoRawIdentity() throws Exception {
        var authors = mock(GitCommitAuthors.class);
        var history = new GitHistory(manager, authors);
        try (Git git = repository()) {
            String base = head(git);
            Files.writeString(source.resolve("README.md"), "Introduction\nRepository\n");
            String next = commit(git, "Preface");
            prepare();
            when(authors.readable(KEY, List.of(next))).thenReturn(true);
            assertThat(history.blame(KEY, next, "README.md", 1, 1))
                    .containsExactly(new GitHistory.Origin(1, next, "README.md", 1));
            assertThat(history.blame(KEY, next, "README.md", 1, 2)).isNull();
            when(authors.readable(KEY, List.of(next, base))).thenReturn(true);
            assertThat(history.blame(KEY, next, "README.md", 1, 2))
                    .containsExactly(
                            new GitHistory.Origin(1, next, "README.md", 1),
                            new GitHistory.Origin(2, base, "README.md", 1));
            assertThat(history.blame(KEY, next, "README.md", 1, 3)).isNull();
            assertThat(history.blame(KEY, next, "README.md", 0, 1)).isNull();
            assertThat(history.blame(KEY, next, "README.md", 1, 1001)).isNull();
            assertThat(history.blame(KEY, next, "missing", 1, 1)).isNull();
        }
    }

    @Test
    void shouldDistinguishTheLinesOfEachCommitFromTheWholeChangeAndMissingObjects() throws Exception {
        var diff = new GitDiff(manager);
        try (Git git = repository()) {
            String root = head(git);
            Files.writeString(source.resolve("README.md"), "First\n");
            String first = commit(git, "First");
            Files.writeString(source.resolve("README.md"), "Second\n");
            Files.write(source.resolve("data"), new byte[] {1, 0, 3});
            String second = commit(git, "Second");
            prepare();

            var initial = (GitDiff.Changes) diff.read(KEY, null, root, "README.md");
            assertThat(initial.merge()).isFalse();
            var added = initial.files().getFirst();
            assertThat(added.path()).isEqualTo("README.md");
            assertThat(added.status()).isEqualTo("ADD");
            assertThat(added.additions()).isOne();
            assertThat(added.patch()).contains("+Repository");
            var change = (GitDiff.Changes) diff.read(KEY, root, second, null);
            assertThat(change.files()).hasSize(2);
            assertThat(change.files().getFirst().patch()).isNull();
            var whole = (GitDiff.Changes) diff.read(KEY, root, second, "README.md");
            assertThat(whole.files().getFirst().patch())
                    .contains("-Repository", "+Second")
                    .doesNotContain("First");
            var binary = change.files().getLast();
            assertThat(binary.binary()).isTrue();
            assertThat(binary.patch()).isNull();
            var single = (GitDiff.Changes) diff.read(KEY, first, second, "README.md");
            assertThat(single.files()).hasSize(1);
            var modified = single.files().getFirst();
            assertThat(modified.status()).isEqualTo("MODIFY");
            assertThat(modified.deletions()).isOne();
            assertThat(modified.patch()).contains("-First", "+Second").doesNotContain("Repository");
            assertThat(diff.read(KEY, null, first, null)).isEqualTo(GitDiff.Gap.UNAVAILABLE);
            assertThat(diff.read(KEY, first, second, "missing")).isEqualTo(GitDiff.Gap.UNAVAILABLE);
            assertThat(diff.read(KEY, "abc", second, null)).isEqualTo(GitDiff.Gap.UNAVAILABLE);
            assertThat(diff.read(KEY, root, "e".repeat(40), null)).isEqualTo(GitDiff.Gap.UNAVAILABLE);
        }
    }

    @Test
    void shouldReturnRenamesAtTheNewPathAndReportTooLargeWithoutAPartialPatch() throws Exception {
        var diff = new GitDiff(manager);
        try (Git git = repository()) {
            String root = head(git);
            Files.move(source.resolve("README.md"), source.resolve("guide.md"));
            git.rm().addFilepattern("README.md").call();
            String renamed = commit(git, "Move");
            Files.writeString(source.resolve("log"), "entry\n".repeat(180_000));
            String big = commit(git, "Log");
            prepare();
            var moved = (GitDiff.Changes) diff.read(KEY, root, renamed, "guide.md");
            assertThat(moved.files().getFirst().previousPath()).isEqualTo("README.md");
            assertThat(moved.files().getFirst().status()).isEqualTo("RENAME");
            var inventory = (GitDiff.Changes) diff.read(KEY, root, big, null);
            assertThat(inventory.files()).hasSize(2).allMatch(file -> file.patch() == null);
            assertThat(diff.read(KEY, renamed, big, "log")).isEqualTo(GitDiff.Gap.TOO_LARGE);
            var only = (GitDiff.Changes) diff.read(KEY, root, big, "guide.md");
            assertThat(only.files()).isEqualTo(moved.files());
        }
    }

    @Test
    void shouldMirrorBranchesAndTagsAndFollowTheUpstream() throws Exception {
        try (Git git = repository()) {
            prepare();
            String main = head(git);
            assertThat(manager.isRepositoryCloned(KEY)).isTrue();
            assertThat(manager.resolveBranchHead(KEY, "main")).isEqualTo(main);
            assertThat(manager.commitExists(KEY, main)).isTrue();
            assertThat(manager.commitExists(KEY, "b".repeat(40))).isFalse();

            git.checkout().setCreateBranch(true).setName("feature").call();
            String feature = commit(git, "Feature");
            git.tag().setName("v1").setSigned(false).call();
            git.checkout().setName("main").call();
            git.branchDelete().setBranchNames("feature").setForce(true).call();
            prepare();
            assertThat(manager.resolveBranchHead(KEY, "feature")).isNull();
            List<String> messages = new ArrayList<>();
            manager.forEachCommitSignature(KEY, main, feature, commit -> messages.add(commit.message()));
            assertThat(messages).containsExactly("Feature");
        }
    }

    /** A commit that a merge brought in counts; one that the base already holds does not. */
    @Test
    void shouldListWhoEachCommitOfARangeNames() throws Exception {
        try (Git git = repository()) {
            String shared = commitBy(git, "Shared", "base@example.com", "base@example.com");
            git.checkout().setCreateBranch(true).setName("other").call();
            String merged = commitBy(git, "Merged", "merged@example.com", "noreply@github.com");
            git.checkout().setName("main").call();
            git.checkout().setCreateBranch(true).setName("feature").call();
            String own = commitBy(
                    git, "Own\n\nCo-authored-by: Ada <ada@example.com>\n", "own@example.com", "own@example.com");
            String merge = git.merge()
                    .include(ObjectId.fromString(merged))
                    .setCommit(true)
                    .setMessage("Merge other")
                    .call()
                    .getNewHead()
                    .name();
            prepare();

            var authors = mock(GitCommitAuthors.class);
            var history = new GitHistory(manager, authors);
            assertThat(history.commit(KEY, merge)).isNull();
            assertThat(history.nonMergeCommits(KEY, shared, merge, 2)).isNull();
            when(authors.readable(eq(KEY), anyList())).thenReturn(true);
            var result = Objects.requireNonNull(history.commit(KEY, merge));
            assertThat(result.parentShas()).containsExactly(own, merged);
            var mergeDiff = (GitDiff.Changes) new GitDiff(manager).read(KEY, own, merge, null);
            assertThat(mergeDiff.merge()).isTrue();
            assertThat(history.nonMergeCommits(KEY, shared, merge, 1)).isNull();
            assertThat(history.nonMergeCommits(KEY, shared, merge, 2))
                    .extracting(GitHistory.Entry::sha)
                    .containsExactlyInAnyOrder(own, merged);
            assertThat(history.nonMergeCommits(KEY, merge, merge, 0)).isEmpty();

            Map<String, CommitSignature> named = new HashMap<>();
            manager.forEachCommitSignature(KEY, shared, merge, commit -> named.put(commit.sha(), commit));

            assertThat(named).containsOnlyKeys(own, merged, merge);
            assertThat(Objects.requireNonNull(named.get(merged)).authorEmail()).isEqualTo("merged@example.com");
            assertThat(Objects.requireNonNull(named.get(merged)).committerEmail())
                    .isEqualTo("noreply@github.com");
            var signature = Objects.requireNonNull(named.get(own));
            assertThat(signature.message()).contains("Co-authored-by: Ada <ada@example.com>");
            assertThat(signature.toString()).doesNotContain("@");
        }
    }

    /** A damaged mirror is a Git failure that a caller can tell, never an unchecked error of the walk. */
    @Test
    void shouldFailAsAGitOperationWhenTheMirrorLacksACommitOfTheRange() throws Exception {
        try (Git git = repository()) {
            String base = head(git);
            prepare();
            String head;
            try (Git mirror = Git.open(fabric.resolve("mirrors/100/1.git").toFile());
                    var inserter = mirror.getRepository().newObjectInserter();
                    var walk = new RevWalk(mirror.getRepository())) {
                var commit = new CommitBuilder();
                commit.setTreeId(walk.parseCommit(ObjectId.fromString(base)).getTree());
                commit.setParentId(ObjectId.fromString("d".repeat(40)));
                commit.setAuthor(new PersonIdent("Test", "test@example.com"));
                commit.setCommitter(new PersonIdent("Test", "test@example.com"));
                commit.setMessage("Its parent is lost");
                head = inserter.insert(commit).name();
                inserter.flush();
            }

            assertThatThrownBy(() -> manager.forEachCommitSignature(KEY, base, head, commit -> {}))
                    .isInstanceOf(GitRepositoryManager.GitOperationException.class);
        }
    }

    private static String commitBy(Git git, String message, String author, String committer) throws Exception {
        return git.commit()
                .setSign(false)
                .setAllowEmpty(true)
                .setMessage(message)
                .setAuthor("Test", author)
                .setCommitter("Test", committer)
                .call()
                .name();
    }

    @Test
    void shouldListTheCommitsOfARangeWithTheirFileChanges() throws Exception {
        try (Git git = repository()) {
            String main = head(git);
            git.checkout().setCreateBranch(true).setName("feature").call();
            Files.writeString(source.resolve("README.md"), "Repository\n\nUsage\n");
            String first = commit(git, "docs: describe usage");
            Files.writeString(source.resolve("a.txt"), "a\n");
            Files.writeString(source.resolve("b.txt"), "b\n");
            String second = commit(git, "feat: add a and b\n\n\nCloses #7\n");
            prepare();

            Map<String, CommitDetails> commits = new HashMap<>();
            manager.forEachCommitBetween(KEY, main, second, commit -> commits.put(commit.sha(), commit));

            assertThat(commits).containsOnlyKeys(first, second);
            assertThat(Objects.requireNonNull(commits.get(first)).fileChanges())
                    .singleElement()
                    .satisfies(change -> {
                        assertThat(change.filename()).isEqualTo("README.md");
                        assertThat(change.changeType()).isEqualTo(ChangeType.MODIFIED);
                        assertThat(change.additions()).isEqualTo(2);
                    });
            assertThat(Objects.requireNonNull(commits.get(second)).fileChanges())
                    .extracting(CommitDetails.FileChange::filename, CommitDetails.FileChange::changeType)
                    .containsExactlyInAnyOrder(
                            Tuple.tuple("a.txt", ChangeType.ADDED), Tuple.tuple("b.txt", ChangeType.ADDED));
            assertThat(Objects.requireNonNull(commits.get(second)).message()).isEqualTo("feat: add a and b");
            assertThat(Objects.requireNonNull(commits.get(second)).messageBody())
                    .isEqualTo("Closes #7");
            assertThat(Objects.requireNonNull(commits.get(second)).rawMessage())
                    .isEqualTo("feat: add a and b\n\n\nCloses #7\n");
            assertThat(Objects.requireNonNull(commits.get(second)).parentShas()).containsExactly(first);
        }
    }

    @Test
    void shouldRebuildTheMirrorWhenTheUpstreamChanges() throws Exception {
        try (Git git = repository()) {
            prepare();
            String first = head(git);
            Path other = Files.createDirectory(temporary.resolve("other"));
            String second;
            try (Git otherGit = Git.init()
                    .setInitialBranch("main")
                    .setDirectory(other.toFile())
                    .call()) {
                GitTestFixtures.disableSigning(otherGit.getRepository());
                Files.writeString(other.resolve("other.txt"), "other\n");
                otherGit.add().addFilepattern(".").call();
                second = otherGit.commit()
                        .setSign(false)
                        .setMessage("Other")
                        .setAuthor("Test", "test@example.com")
                        .setCommitter("Test", "test@example.com")
                        .call()
                        .name();
            }
            manager.ensureRepository(KEY, other.toUri().toString(), null);
            assertThat(manager.commitExists(KEY, second)).isTrue();
            assertThat(manager.commitExists(KEY, first)).isFalse();
        }
    }

    @Test
    void shouldFetchAPinnedCommitFromItsRefAndRefuseARefThatDoesNotCarryIt() throws Exception {
        try (Git git = repository()) {
            prepare();
            git.checkout().setCreateBranch(true).setName("feature").call();
            Files.writeString(source.resolve("feature.txt"), "feature\n");
            String head = commit(git, "Feature");

            assertThat(manager.commitExists(KEY, head)).isFalse();
            assertThat(manager.fetchRemoteCommit(KEY, source.toUri().toString(), "refs/heads/feature", head, null))
                    .isTrue();
            assertThat(manager.commitExists(KEY, head)).isTrue();
            assertThat(manager.fetchRemoteCommit(
                            KEY, source.toUri().toString(), "refs/heads/main", "b".repeat(40), null))
                    .isFalse();
            assertThatThrownBy(() ->
                            manager.fetchRemoteCommit(KEY, source.toUri().toString(), "refs/heads/missing", head, null))
                    .isInstanceOf(GitRepositoryManager.GitOperationException.class);
        }
    }

    @Test
    void shouldStageFullSourceHistoryAndBinariesWhenReadingASnapshot() throws Exception {
        try (Git git = repository()) {
            Files.writeString(source.resolve("large.txt"), "source\n".repeat(300_000));
            Files.write(source.resolve("image.bin"), new byte[64 * 1024]);
            Files.writeString(source.resolve("run.sh"), "#!/bin/sh\n");
            Files.setPosixFilePermissions(source.resolve("run.sh"), PosixFilePermissions.fromString("rwxr-xr-x"));
            String sha = commit(git, "Add full source");
            git.tag().setName("v1").setSigned(false).call();
            prepare();
            Path staging;
            try (var snapshot = snapshots.readTreeSnapshot(KEY, sha, sha)) {
                staging = snapshot.stagingDir();
                assertThat(staging).startsWith(fabric);
                assertThat(staging)
                        .startsWith(fabric.resolve(".evidence-spool").resolve(Long.toString(KEY.workspaceId())));
                assertThat(snapshot.complete()).isTrue();
                assertThat(snapshot.commitSha()).isEqualTo(sha);
                assertThat(snapshot.visitedFiles()).isEqualTo(4);
                assertThat(snapshot.totalBytes())
                        .isGreaterThanOrEqualTo(
                                Files.size(source.resolve("large.txt")) + Files.size(source.resolve("image.bin")));
                assertThat(staging.resolve(".git/HEAD")).isRegularFile();
                assertThat(Files.readString(staging.resolve(".git/HEAD")).strip())
                        .isEqualTo(sha);
                assertThat(Files.readString(staging.resolve(".git/hephaestus-captured-refs")))
                        .as("the checkout exposes no branch or tag, so it records none")
                        .isEmpty();
                assertThat(Files.mismatch(source.resolve("large.txt"), staging.resolve("large.txt")))
                        .isEqualTo(-1);
                assertThat(Files.mismatch(source.resolve("image.bin"), staging.resolve("image.bin")))
                        .isEqualTo(-1);
                assertThat(Files.isExecutable(staging.resolve("run.sh"))).isTrue();
                assertThat(Files.readString(staging.resolve(".git/config")))
                        .doesNotContain("[remote", "credential", "extraHeader", "url");
                Process log =
                        new ProcessBuilder("git", "-C", staging.toString(), "rev-list", "--count", "HEAD").start();
                assertThat(new String(log.getInputStream().readAllBytes(), UTF_8).trim())
                        .isEqualTo("2");
                assertThat(log.waitFor()).isZero();
            }
            assertThat(staging).doesNotExist();
        }
    }

    /**
     * A pull request checkout holds its two commits and nothing of the rest of the repository, so a push to another
     * branch or a new tag changes nothing that a practice can read in it, and its tree identity stays the pair.
     */
    @Test
    void shouldCaptureOnlyTheReviewedAndBaseCommitsSoAnotherBranchOrTagChangesNothingItCanRead() throws Exception {
        try (Git git = repository()) {
            String base = Objects.requireNonNull(git.getRepository().resolve(Constants.HEAD))
                    .name();
            git.checkout().setCreateBranch(true).setName("topic").call();
            Files.writeString(source.resolve("change.txt"), "The reviewed change.\n");
            String head = commit(git, "The reviewed change");
            git.checkout().setName("main").call();
            Files.writeString(source.resolve("main.txt"), "Main moved on.\n");
            String mainTip = commit(git, "Main moves on");
            prepare();
            try (var captured = snapshots.readTreeSnapshot(KEY, head, base);
                    var checkout = Git.open(captured.stagingDir().toFile())) {
                var repository = checkout.getRepository();
                assertThat(repository.getRefDatabase().getRefs())
                        .as("no branch or tag of the repository")
                        .extracting(Ref::getName)
                        .containsExactly(Constants.HEAD);
                assertThat(Objects.requireNonNull(repository.resolve(Constants.HEAD))
                                .name())
                        .isEqualTo(head);
                assertThat(repository.getObjectDatabase().has(ObjectId.fromString(base)))
                        .as("the base, for the change")
                        .isTrue();
                assertThat(repository.getObjectDatabase().has(ObjectId.fromString(mainTip)))
                        .as("not the rest of the repository")
                        .isFalse();
                assertThat(Files.readString(
                                captured.stagingDir().resolve(".git/" + GitRepositoryManager.CAPTURED_REFS)))
                        .isEmpty();
            }

            git.checkout().setCreateBranch(true).setName("unrelated-work").call();
            Files.writeString(source.resolve("unrelated.txt"), "Another developer's work.\n");
            commit(git, "Unrelated work");
            git.tag().setName("v1").setMessage("A release").setSigned(false).call();
            prepare();
            try (var again = snapshots.readTreeSnapshot(KEY, head, base);
                    var checkout = Git.open(again.stagingDir().toFile())) {
                assertThat(checkout.getRepository().getRefDatabase().getRefs())
                        .extracting(Ref::getName)
                        .containsExactly(Constants.HEAD);
            }
            assertThat(GitTreeSnapshots.treeIdentity(head, base)).isEqualTo(head + ":" + base);
        }
    }

    @Test
    void shouldExportNoRefOfTheMirrorWhateverItsPrivatePins() throws Exception {
        try (Git git = repository()) {
            String main = Objects.requireNonNull(git.getRepository().resolve(Constants.HEAD))
                    .name();
            prepare();
            git.checkout().setCreateBranch(true).setName("temporary-review").call();
            Files.writeString(source.resolve("private.txt"), "Retained by the old review only.\n");
            String retained = commit(git, "Retained review");
            manager.fetchRemoteCommit(KEY, source.toUri().toString(), "refs/heads/temporary-review", retained, null);
            git.checkout().setName("main").call();
            git.branchDelete().setBranchNames("temporary-review").setForce(true).call();
            prepare();
            var other = mirrors(true, LIMIT, fabric.resolve("other-role"));
            other.manager().ensureRepository(KEY, source.toUri().toString(), null);
            try (var first = snapshots.readTreeSnapshot(KEY, main, main);
                    var second = other.snapshots().readTreeSnapshot(KEY, main, main);
                    var exported = Git.open(first.stagingDir().toFile());
                    var otherExport = Git.open(second.stagingDir().toFile())) {
                assertThat(exported.getRepository().getRefDatabase().getRefs())
                        .extracting(Ref::getName)
                        .containsExactly(Constants.HEAD);
                assertThat(otherExport.getRepository().getRefDatabase().getRefs())
                        .extracting(Ref::getName)
                        .containsExactly(Constants.HEAD);
            }
            try (var retainedCapture = snapshots.readTreeSnapshot(KEY, retained, retained);
                    var exported = Git.open(retainedCapture.stagingDir().toFile())) {
                assertThat(exported.getRepository().resolve(Constants.HEAD)).isEqualTo(ObjectId.fromString(retained));
                assertThat(exported.getRepository().getRefDatabase().getRefsByPrefix(GitRepositoryManager.REVIEW_REFS))
                        .isEmpty();
            }
        }
    }

    @Test
    void shouldSnapshotAReviewHeadNoBranchReachesAnyMore() throws Exception {
        try (Git git = repository()) {
            prepare();
            git.checkout().setCreateBranch(true).setName("feature").call();
            Files.writeString(source.resolve("feature.txt"), "feature\n");
            String head = commit(git, "Feature");
            manager.fetchRemoteCommit(KEY, source.toUri().toString(), "refs/heads/feature", head, null);
            git.checkout().setName("main").call();
            git.branchDelete().setBranchNames("feature").setForce(true).call();
            prepare();
            try (var snapshot = snapshots.readTreeSnapshot(KEY, head, head)) {
                assertThat(snapshot.stagingDir().resolve("feature.txt")).isRegularFile();
                assertThat(snapshot.stagingDir().resolve(".git/refs/remotes/origin/feature"))
                        .doesNotExist();
            }
        }
    }

    @Test
    void shouldRepresentGitSymlinksAsTextWithoutReadingTheirTargets() throws Exception {
        try (Git git = repository()) {
            Files.writeString(temporary.resolve("secret"), "outside");
            Files.createSymbolicLink(source.resolve("link"), Path.of("../../secret"));
            String sha = commit(git, "Add link");
            prepare();
            try (var snapshot = snapshots.readTreeSnapshot(KEY, sha, sha)) {
                assertThat(snapshot.stagingDir().resolve("link")).isRegularFile();
                assertThat(Files.isSymbolicLink(snapshot.stagingDir().resolve("link")))
                        .isFalse();
                assertThat(Files.readString(snapshot.stagingDir().resolve("link")))
                        .isEqualTo("../../secret");
                assertThat(snapshot.limitations()).isEmpty();
            }
        }
    }

    @Test
    void shouldNameSubmodulesAndBackslashPathsAsLimitations() throws Exception {
        try (Git git = repository()) {
            Files.writeString(source.resolve("back\\slash.txt"), "windows\n");
            String sha = commit(git, "Add a path Windows cannot hold");
            ObjectId withSubmodule;
            try (var inserter = git.getRepository().newObjectInserter();
                    var walk = new RevWalk(git.getRepository())) {
                var tree = new TreeFormatter();
                tree.append("vendor", FileMode.GITLINK, ObjectId.fromString("c".repeat(40)));
                tree.append(
                        "README.md",
                        FileMode.REGULAR_FILE,
                        inserter.insert(Constants.OBJ_BLOB, "Repository\n".getBytes(UTF_8)));
                CommitBuilder commit = new CommitBuilder();
                commit.setTreeId(inserter.insert(tree));
                commit.setParentId(walk.parseCommit(ObjectId.fromString(sha)));
                PersonIdent ident = new PersonIdent("Test", "test@example.com");
                commit.setAuthor(ident);
                commit.setCommitter(ident);
                commit.setMessage("Add submodule");
                withSubmodule = inserter.insert(commit);
                inserter.flush();
            }
            var update = git.getRepository().updateRef("refs/heads/main");
            update.setNewObjectId(withSubmodule);
            update.forceUpdate();
            prepare();
            try (var snapshot = snapshots.readTreeSnapshot(KEY, sha, sha)) {
                assertThat(snapshot.limitations()).containsExactly(GitTreeSnapshots.TREE_LIMITATION_UNSAFE_PATH);
                assertThat(snapshot.complete()).isFalse();
                assertThat(snapshot.stagingDir().resolve("back\\slash.txt")).doesNotExist();
                assertThat(snapshot.stagingDir().resolve("README.md")).isRegularFile();
            }
            try (var snapshot = snapshots.readTreeSnapshot(KEY, withSubmodule.name(), withSubmodule.name())) {
                assertThat(snapshot.limitations()).containsExactly(GitTreeSnapshots.TREE_LIMITATION_SUBMODULE);
                assertThat(snapshot.stagingDir().resolve("README.md")).isRegularFile();
            }
        }
    }

    @Test
    void shouldRestoreTheOriginalCheckoutFromItsOwnCommitsAfterTheBranchesMoved() throws Exception {
        try (Git git = repository()) {
            String base = head(git);
            Files.writeString(source.resolve("back\\slash.txt"), "windows\n");
            String original = commit(git, "Reviewed change");
            prepare();
            GitTreeSnapshots.GitTreeSnapshot captured = snapshots.readTreeSnapshot(KEY, original, original);
            captured.close();
            String later = commit(git, "Pushed after the review");
            git.tag().setName("later").setSigned(false).call();
            prepare();

            try (var restored = snapshots.readOriginalSnapshot(KEY, original, List.of(base, original))) {
                assertThat(restored.treeSha()).isEqualTo(captured.treeSha());
                assertThat(restored.totalBytes()).isEqualTo(captured.totalBytes());
                assertThat(restored.visitedFiles()).isEqualTo(captured.visitedFiles());
                assertThat(restored.limitations()).isEqualTo(captured.limitations());
                assertThat(restored.complete()).isFalse();
                assertThat(restored.stagingDir().resolve("back\\slash.txt")).doesNotExist();
                assertThat(Files.readString(restored.stagingDir().resolve(".git/HEAD"))
                                .strip())
                        .isEqualTo(original);
                assertThat(restored.stagingDir().resolve(".git/refs/remotes")).doesNotExist();
                assertThat(restored.stagingDir().resolve(".git/hephaestus-captured-refs"))
                        .doesNotExist();
                try (Git checkout = Git.open(restored.stagingDir().toFile())) {
                    var objects = checkout.getRepository().getObjectDatabase();
                    assertThat(objects.has(ObjectId.fromString(base))).isTrue();
                    assertThat(objects.has(ObjectId.fromString(later))).isFalse();
                }
            }

            // An original commit the mirror does not hold is refused before source content is written, not
            // replaced.
            assertThatThrownBy(() -> snapshots.readOriginalSnapshot(KEY, original, List.of("d".repeat(40))))
                    .isInstanceOf(GitRepositoryManager.GitOperationException.class);
            // The original bound still applies.
            assertThatThrownBy(() ->
                            mirrors(true, 63, fabric).snapshots().readOriginalSnapshot(KEY, original, List.of(base)))
                    .isInstanceOf(GitRepositoryManager.SnapshotTooLargeException.class)
                    .hasMessage("Repository snapshot exceeds hephaestus.git.max-snapshot-bytes");
            assertThat(stagingDirectories()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldOwnTheOriginalCheckoutWithoutDeferredGcWhileMirrorFetchStillSchedulesGc(boolean original)
            throws Exception {
        try (Git git = repository()) {
            var sourceConfig = git.getRepository().getConfig();
            sourceConfig.setBoolean("fetch", null, "autoGC", true);
            sourceConfig.save();
            String base = head(git);
            Files.writeString(source.resolve("README.md"), "Reviewed\n");
            String sha = commit(git, "Reviewed content");
            String treeSha;
            try (var walk = new RevWalk(git.getRepository())) {
                treeSha = walk.parseCommit(ObjectId.fromString(sha)).getTree().name();
            }
            Files.writeString(source.resolve("README.md"), "Later\n");
            String later = commit(git, "Later content");

            // New repositories inherit this in-memory config; no user config file is written.
            var inherited = SystemReader.getInstance().getUserConfig();
            String inheritedBefore = inherited.toText();
            try {
                inherited.setBoolean("fetch", null, "autoGC", true);
                inherited.setBoolean("gc", null, "autoDetach", false);
                prepare();
                Path mirror = fabric.resolve("mirrors/100/1.git");
                try (Git mirrorGit = Git.open(mirror.toFile())) {
                    var mirrorConfig = mirrorGit.getRepository().getConfig();
                    mirrorConfig.setBoolean("fetch", null, "autoGC", true);
                    mirrorConfig.setBoolean("gc", null, "autoDetach", true);
                    mirrorConfig.save();
                }
                byte[] sourceConfigBefore = Files.readAllBytes(source.resolve(".git/config"));
                byte[] mirrorConfigBefore = Files.readAllBytes(mirror.resolve("config"));
                inherited.setBoolean("gc", null, "autoDetach", true);

                @Nullable
                ExecutorService previousExecutor = (ExecutorService) ReflectionTestUtils.getField(GC.class, "executor");
                var deferredGc = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
                var started = new CountDownLatch(1);
                var release = new CountDownLatch(1);
                var blocker = deferredGc.submit(() -> {
                    started.countDown();
                    release.await();
                    return null;
                });
                GitTreeSnapshots.@Nullable GitTreeSnapshot snapshot = null;
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                    GC.setExecutor(deferredGc);
                    snapshot = original
                            ? snapshots.readOriginalSnapshot(KEY, sha, List.of(base, sha))
                            : snapshots.readTreeSnapshot(KEY, sha, sha);
                    Path staging = snapshot.stagingDir();
                    assertThat(snapshot.commitSha()).isEqualTo(sha);
                    assertThat(snapshot.treeSha()).isEqualTo(treeSha);
                    assertThat(snapshot.complete()).isTrue();
                    assertThat(snapshot.limitations()).isEmpty();
                    assertThat(Files.readString(staging.resolve("README.md"))).isEqualTo("Reviewed\n");
                    try (Git checkout = Git.open(staging.toFile())) {
                        assertThat(head(checkout)).isEqualTo(sha);
                        assertThat(checkout.getRepository().getObjectDatabase().has(ObjectId.fromString(base)))
                                .isTrue();
                        assertThat(checkout.getRepository().getObjectDatabase().has(ObjectId.fromString(later)))
                                .as("no commit of the rest of the repository")
                                .isFalse();
                    }
                    assertThat(Files.readAllBytes(source.resolve(".git/config")))
                            .isEqualTo(sourceConfigBefore);
                    assertThat(Files.readAllBytes(mirror.resolve("config"))).isEqualTo(mirrorConfigBefore);
                    assertThat(staging.resolve(".git/gc.log.lock")).doesNotExist();
                    assertThat(deferredGc.getQueue()).isEmpty();

                    prepare();

                    assertThat(manager.resolveBranchHead(KEY, "main")).isEqualTo(later);
                    assertThat(mirror.resolve("gc.log.lock")).isRegularFile();
                    assertThat(deferredGc.getQueue()).hasSize(1);
                    assertThat(Files.readAllBytes(source.resolve(".git/config")))
                            .isEqualTo(sourceConfigBefore);
                    assertThat(Files.readAllBytes(mirror.resolve("config"))).isEqualTo(mirrorConfigBefore);
                } finally {
                    // Native GC takes its log lock before submission; drain it before deleting its repository.
                    release.countDown();
                    deferredGc.shutdown();
                    try {
                        blocker.get(5, TimeUnit.SECONDS);
                        assertThat(deferredGc.awaitTermination(5, TimeUnit.SECONDS))
                                .isTrue();
                        if (snapshot != null) snapshot.close();
                    } finally {
                        GC.setExecutor(previousExecutor);
                    }
                }
            } finally {
                inherited.fromText(inheritedBefore);
            }
            assertThat(stagingDirectories()).isEmpty();
        }
    }

    @Test
    void shouldRefuseTheSnapshotWhenItExceedsMaxSnapshotBytes() throws Exception {
        try (Git git = repository()) {
            String sha = commit(git, "Second");
            prepare();
            var guarded = mirrors(true, 63, fabric).snapshots();
            assertThatThrownBy(() -> guarded.readTreeSnapshot(KEY, sha, sha))
                    .isInstanceOf(GitRepositoryManager.SnapshotTooLargeException.class)
                    .hasMessage("Repository snapshot exceeds hephaestus.git.max-snapshot-bytes");
            assertThat(stagingDirectories()).isEmpty();
        }
    }

    @Test
    void shouldMeasureTheReviewedHistoryRatherThanEverythingTheMirrorHolds() throws Exception {
        try (Git git = repository()) {
            String small = commit(git, "Second");
            prepare();
            byte[] large = new byte[64 * 1024];
            new Random(5).nextBytes(large);
            // An object that no reviewed commit reaches, as a deleted branch or another fetch leaves in the mirror.
            try (Git mirror = Git.open(fabric.resolve("mirrors/100/1.git").toFile());
                    ObjectInserter inserter = mirror.getRepository().newObjectInserter()) {
                inserter.insert(Constants.OBJ_BLOB, large);
                inserter.flush();
            }
            var bounded = mirrors(true, 16 * 1024, fabric).snapshots();

            try (var snapshot = bounded.readTreeSnapshot(KEY, small, small)) {
                assertThat(snapshot.stagingDir().resolve("README.md")).hasContent("Repository\n");
            }

            // The same content in the reviewed history counts, though the reviewed tree no longer holds it.
            Files.write(source.resolve("large.bin"), large);
            commit(git, "Large");
            git.rm().addFilepattern("large.bin").call();
            String removed = commit(git, "Remove");
            prepare();
            assertThatThrownBy(() -> bounded.readTreeSnapshot(KEY, removed, removed))
                    .isInstanceOf(GitRepositoryManager.SnapshotTooLargeException.class);
            assertThat(stagingDirectories()).isEmpty();
        }
    }

    @Test
    void shouldStopRangeConsumptionWhenCommitPersistenceFails() throws Exception {
        try (Git git = repository()) {
            commit(git, "Second");
            String head = commit(git, "Third");
            prepare();
            List<String> received = new ArrayList<>();
            var failure = new IllegalStateException("Persistence failed");
            assertThatThrownBy(() -> manager.forEachCommitInRange(KEY, null, head, shas -> Set.of(), details -> {
                        received.add(details.sha());
                        throw failure;
                    }))
                    .isSameAs(failure);
            assertThat(received).hasSize(1);
            assertThatThrownBy(() -> manager.forEachCommitInRange(
                            KEY,
                            null,
                            head,
                            shas -> {
                                throw failure;
                            },
                            details -> {}))
                    .isSameAs(failure);
            received.clear();
            manager.forEachCommitInRange(KEY, null, head, shas -> Set.of(), details -> received.add(details.sha()));
            assertThat(received).hasSize(3).contains(head);
        }
    }

    @ParameterizedTest
    @MethodSource(RejectedInboxWrite.REFUSALS)
    void shouldHandAWriteTheInboxRefusedBackToTheInboxFromTheWalk(RuntimeException refused) throws Exception {
        try (Git git = repository()) {
            String head = commit(git, "Second");
            prepare();
            List<String> received = new ArrayList<>();

            assertThatThrownBy(() -> RejectedInboxWrite.during(
                            refused,
                            attempt -> manager.forEachCommitInRange(KEY, null, head, shas -> Set.of(), details -> {
                                received.add(details.sha());
                                attempt.claim("capture");
                            })))
                    .isSameAs(refused);

            assertThat(received).hasSize(1);
        }
    }

    /** No author line, and an author line with a time that is out of range. */
    @ParameterizedTest
    @ValueSource(strings = {"", "author Test <test@example.com> 99999999999999999 +0000\n"})
    void shouldReportACommitWithNoReadableAuthorAsAFailedRead(String author) throws Exception {
        try (Git git = repository()) {
            var upstream = git.getRepository();
            String corrupt;
            try (var inserter = upstream.newObjectInserter()) {
                String tree =
                        Objects.requireNonNull(upstream.resolve("HEAD^{tree}")).name();
                corrupt = inserter.insert(
                                Constants.OBJ_COMMIT,
                                ("tree " + tree + "\n" + author
                                                + "committer Test <test@example.com> 1700000000 +0000\n\nCorrupt\n")
                                        .getBytes(UTF_8))
                        .name();
                inserter.flush();
            }
            var update = upstream.updateRef("refs/heads/corrupt");
            update.setNewObjectId(ObjectId.fromString(corrupt));
            update.update();
            prepare();
            List<CommitDetails> received = new ArrayList<>();

            assertThatThrownBy(() -> manager.forEachCommitInRange(KEY, null, corrupt, shas -> Set.of(), received::add))
                    .isInstanceOf(GitRepositoryManager.GitOperationException.class);

            assertThat(received).isEmpty();
        }
    }

    @Test
    void shouldReportAMirrorThatJGitCannotCreateAsAFailedGitOperation() throws Exception {
        try (Git git = repository()) {
            var unavailable = mockStatic(Git.class, invocation -> {
                if (invocation.getMethod().getName().equals("init"))
                    throw new JGitInternalException("Mirror initialization failed");
                return invocation.callRealMethod();
            });
            try (unavailable) {
                assertThatThrownBy(this::prepare)
                        .isInstanceOf(GitRepositoryManager.GitOperationException.class)
                        .hasCauseInstanceOf(JGitInternalException.class);
            }
            assertThat(git.getRepository().resolve(Constants.HEAD)).isNotNull();
        }
    }

    @Test
    void shouldCaptureRenameStatisticsAndParentIdentity() throws Exception {
        try (Git git = repository()) {
            String parent = head(git);
            Files.move(source.resolve("README.md"), source.resolve("renamed.md"));
            git.add().addFilepattern(".").setUpdate(true).call();
            String head = commit(git, "Rename\n\nBody");
            prepare();
            List<CommitDetails> commits = new ArrayList<>();
            manager.forEachCommitInRange(KEY, parent, head, shas -> Set.of(), commits::add);
            assertThat(commits).hasSize(1);
            var captured = commits.getFirst();
            assertThat(captured.sha()).isEqualTo(head);
            assertThat(captured.parentShas()).containsExactly(parent);
            assertThat(captured.message()).isEqualTo("Rename");
            assertThat(captured.messageBody()).isEqualTo("Body");
            assertThat(captured.authorEmail()).isEqualTo("test@example.com");
            assertThat(captured.fileChanges()).singleElement().satisfies(change -> {
                assertThat(change.changeType()).isEqualTo(ChangeType.RENAMED);
                assertThat(change.filename()).isEqualTo("renamed.md");
                assertThat(change.previousFilename()).isEqualTo("README.md");
                assertThat(change.changes()).isZero();
            });
        }
    }

    @Test
    void shouldResumeFromCapturedShasAfterAFailedWalk() throws Exception {
        try (Git git = repository()) {
            ObjectId tip = chain(git, ObjectId.fromString(head(git)), 601);
            String mainTip = tip.name();
            git.checkout().setCreateBranch(true).setName("feature").call();
            String featureTip = commit(git, "Feature");
            prepare();
            Set<String> persisted = new HashSet<>(Set.of(mainTip));
            List<Integer> pageSizes = new ArrayList<>();
            Function<List<String>, Set<String>> existing = shas -> {
                pageSizes.add(shas.size());
                Set<String> found = new HashSet<>(shas);
                found.retainAll(persisted);
                return found;
            };
            assertThatThrownBy(() -> manager.forEachMissingCommit(KEY, existing, info -> {
                        if (persisted.size() == 5) throw new IllegalStateException("Persistence unavailable");
                        persisted.add(info.sha());
                    }))
                    .isInstanceOf(IllegalStateException.class);
            Set<String> resumed = new HashSet<>();
            manager.forEachMissingCommit(KEY, existing, info -> {
                assertThat(persisted.add(info.sha())).isTrue();
                resumed.add(info.sha());
            });
            assertThat(persisted).hasSize(603).contains(mainTip, featureTip);
            assertThat(resumed).hasSize(598).doesNotContain(mainTip);
            assertThat(pageSizes).contains(256).allMatch(size -> size <= 256);
            manager.forEachMissingCommit(KEY, existing, info -> {
                throw new AssertionError("Reprocessed captured commit");
            });
        }
    }

    @Test
    void shouldPauseTheWalkAtItsPageBudgetWhenMoreCommitsAreMissing() throws Exception {
        try (Git git = repository()) {
            // GitCommitWalks.PAGE_SIZE is 256 and MAX_DETAIL_PAGES_PER_WALK is 32.
            chain(git, ObjectId.fromString(head(git)), 33 * 256);
            prepare();
            List<String> seen = new ArrayList<>();
            manager.forEachMissingCommit(KEY, page -> Set.of(), details -> seen.add(details.sha()));
            assertThat(seen).hasSize(32 * 256);
            Set<String> captured = new HashSet<>(seen);
            manager.forEachMissingCommit(
                    KEY,
                    page -> {
                        Set<String> found = new HashSet<>(page);
                        found.retainAll(captured);
                        return found;
                    },
                    details -> seen.add(details.sha()));
            assertThat(seen).hasSize(33 * 256 + 1);
        }
    }

    @Test
    void shouldResumeAfterThreadInterruption() throws Exception {
        try (Git git = repository()) {
            commit(git, "Second");
            prepare();
            Set<String> persisted = new HashSet<>();
            try {
                assertThatThrownBy(() -> manager.forEachMissingCommit(KEY, shas -> Set.copyOf(persisted), info -> {
                            persisted.add(info.sha());
                            Thread.currentThread().interrupt();
                        }))
                        .isInstanceOf(GitRepositoryManager.GitOperationException.class);
                assertThat(Thread.currentThread().isInterrupted()).isTrue();
            } finally {
                Thread.interrupted();
            }
            assertThat(persisted).hasSize(1);
            manager.forEachMissingCommit(
                    KEY,
                    shas -> Set.copyOf(persisted),
                    info -> assertThat(persisted.add(info.sha())).isTrue());
            assertThat(persisted).hasSize(2);
        }
    }

    @Test
    void shouldNotShareWorkspaceMirrors() throws Exception {
        repository().close();
        prepare();
        assertThat(manager.isRepositoryCloned(KEY)).isTrue();
        assertThat(manager.isRepositoryCloned(new RepositoryKey(200L, 1L))).isFalse();
        assertThat(retention.localRepositories()).containsExactly(KEY);
    }

    @Test
    void shouldKeepAMirrorWhenTheRetentionCheckUnderTheLockHolds() throws Exception {
        repository().close();
        prepare();
        assertThat(retention.deleteUnretainedRepository(KEY, Duration.ofSeconds(5), () -> true))
                .isFalse();
        assertThat(manager.isRepositoryCloned(KEY)).isTrue();
        assertThat(retention.deleteUnretainedRepository(KEY, Duration.ofSeconds(5), () -> false))
                .isTrue();
        assertThat(manager.isRepositoryCloned(KEY)).isFalse();
        assertThat(retention.localRepositories()).isEmpty();
    }

    @Test
    void shouldHandOnEveryCommitOfARangeLongerThanAnyFormerCap() throws Exception {
        try (Git git = repository()) {
            String base = head(git);
            ObjectId tip = chain(git, ObjectId.fromString(base), 501);
            prepare();

            List<String> shas = new ArrayList<>();
            manager.forEachCommitBetween(KEY, base, tip.name(), commit -> shas.add(commit.sha()));

            assertThat(shas)
                    .hasSize(501)
                    .doesNotHaveDuplicates()
                    .contains(tip.name())
                    .doesNotContain(base);
        }
    }

    @Test
    void shouldHandOnTheWholeRangeWithItsTimesParentsAndMessagesWhenCommitDatesRunBackwards() throws Exception {
        try (Git git = repository()) {
            ObjectId base = ObjectId.fromString(head(git));
            ObjectId shared;
            ObjectId first;
            ObjectId late;
            ObjectId merge;
            try (var inserter = git.getRepository().newObjectInserter();
                    var walk = new RevWalk(git.getRepository())) {
                ObjectId tree = walk.parseCommit(base).getTree().getId();
                // A branch committed with a clock behind its parent's.
                shared = commitAt(inserter, tree, 300, "Shared", base);
                first = commitAt(inserter, tree, 400, "First branch\n\nWhy it is needed.", shared);
                late = commitAt(inserter, tree, 100, "Branch with a clock behind\n\nIts own body.", shared);
                merge = commitAt(inserter, tree, 500, "Merge", first, late);
                inserter.flush();
            }
            var update = git.getRepository().updateRef("HEAD");
            update.setNewObjectId(merge);
            update.forceUpdate();
            prepare();

            Map<String, CommitDetails> commits = new HashMap<>();
            manager.forEachCommitBetween(KEY, base.name(), merge.name(), commit -> commits.put(commit.sha(), commit));

            assertThat(commits).containsOnlyKeys(shared.name(), first.name(), late.name(), merge.name());
            CommitDetails behind = Objects.requireNonNull(commits.get(late.name()));
            assertThat(behind.message()).isEqualTo("Branch with a clock behind");
            assertThat(behind.messageBody()).isEqualTo("Its own body.");
            assertThat(behind.authorName()).isEqualTo("Test");
            assertThat(behind.authoredAt()).isEqualTo(Instant.ofEpochSecond(100));
            assertThat(behind.committedAt()).isEqualTo(Instant.ofEpochSecond(100));
            assertThat(behind.parentShas()).containsExactly(shared.name());
            assertThat(Objects.requireNonNull(commits.get(first.name())).messageBody())
                    .isEqualTo("Why it is needed.");
            assertThat(Objects.requireNonNull(commits.get(merge.name())).parentShas())
                    .containsExactly(first.name(), late.name());
            assertThat(Objects.requireNonNull(commits.get(shared.name())).parentShas())
                    .containsExactly(base.name());
        }
    }

    @Test
    void shouldRefuseARangeItCannotReadRatherThanReportItEmpty() throws Exception {
        try (Git git = repository()) {
            String base = head(git);
            prepare();

            assertThatThrownBy(() ->
                            mirrors(false, LIMIT, fabric).manager().forEachCommitBetween(KEY, base, base, commit -> {}))
                    .isInstanceOf(IllegalStateException.class);
            // A head the mirror does not hold is a failed read, never an empty range.
            assertThatThrownBy(() -> manager.forEachCommitBetween(KEY, base, "c".repeat(40), commit -> {}))
                    .isInstanceOf(GitRepositoryManager.GitOperationException.class);
        }
    }

    private Git repository() throws Exception {
        Git git = Git.init()
                .setInitialBranch("main")
                .setDirectory(source.toFile())
                .call();
        GitTestFixtures.disableSigning(git.getRepository());
        Files.writeString(source.resolve("README.md"), "Repository\n");
        commit(git, "Initial commit");
        return git;
    }

    private String commit(Git git, String message) throws Exception {
        git.add().addFilepattern(".").call();
        return git.commit()
                .setSign(false)
                .setAllowEmpty(true)
                .setMessage(message)
                .setAuthor("Test", "test@example.com")
                .setCommitter("Test", "test@example.com")
                .call()
                .name();
    }

    private static String head(Git git) throws IOException {
        ObjectId head = git.getRepository().resolve("HEAD");
        assertThat(head).isNotNull();
        return head.name();
    }

    /** {@code count} empty commits on top of {@code tip}, moved onto HEAD's branch. */
    private static ObjectId chain(Git git, ObjectId tip, int count) throws Exception {
        try (var inserter = git.getRepository().newObjectInserter();
                var walk = new RevWalk(git.getRepository())) {
            ObjectId tree = walk.parseCommit(tip).getTree().getId();
            PersonIdent author = new PersonIdent("Test", "test@example.com");
            for (int i = 0; i < count; i++) {
                CommitBuilder commit = new CommitBuilder();
                commit.setTreeId(tree);
                commit.setParentId(tip);
                commit.setAuthor(author);
                commit.setCommitter(author);
                commit.setMessage("Commit " + i);
                tip = inserter.insert(commit);
            }
            inserter.flush();
        }
        var update = git.getRepository().updateRef("HEAD");
        update.setNewObjectId(tip);
        update.forceUpdate();
        return tip;
    }

    private static ObjectId commitAt(
            ObjectInserter inserter, ObjectId tree, long epochSecond, String message, ObjectId... parents)
            throws IOException {
        PersonIdent ident =
                new PersonIdent("Test", "test@example.com", Instant.ofEpochSecond(epochSecond), ZoneOffset.UTC);
        CommitBuilder commit = new CommitBuilder();
        commit.setTreeId(tree);
        commit.setParentIds(parents);
        commit.setAuthor(ident);
        commit.setCommitter(ident);
        commit.setMessage(message);
        return inserter.insert(commit);
    }

    private void prepare() {
        manager.ensureRepository(KEY, source.toUri().toString(), null);
    }

    private List<Path> cachedCheckouts() throws IOException {
        Path cache = fabric.resolve("mirrors/100/1.git/hephaestus-checkouts");
        if (!Files.isDirectory(cache)) return List.of();
        try (Stream<Path> entries = Files.list(cache)) {
            return entries.toList();
        }
    }

    private List<Path> stagingDirectories() throws IOException {
        Path workspace = fabric.resolve(".evidence-spool/100");
        if (!Files.isDirectory(workspace)) return List.of();
        try (Stream<Path> entries = Files.list(workspace)) {
            return entries.toList();
        }
    }
}
