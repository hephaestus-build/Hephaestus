package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.evidence.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.lang.ref.Reference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;

class GitMirrorRetentionTest extends BaseUnitTest {

    /** What each mirror holds here: three of them with their directories fill more than 80 % of the volume. */
    private static final int BLOCK = 1 << 20;

    private static final long VOLUME = 3L * BLOCK + (BLOCK / 2);
    private static final RepositoryKey OLDEST = new RepositoryKey(1L, 1L);
    private static final RepositoryKey MIDDLE = new RepositoryKey(1L, 2L);
    private static final RepositoryKey NEWEST = new RepositoryKey(2L, 3L);

    /** A node with half of its disk free, so only the volume's budget decides. */
    private static final GitMirrorRetention.NodeDisk ROOMY_NODE =
            path -> new GitMirrorRetention.NodeDisk.Space(100L * BLOCK, 50L * BLOCK);

    @TempDir
    private Path fabric;

    @Mock
    private RepositoryMonitors monitors;

    @Mock
    private ScmItemQueryRepository items;

    private final GitRepositoryLockManager locks = new GitRepositoryLockManager();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    /** A full volume costs a mirror, not the Pod: the review's checkout on the same volume stays. */
    @Test
    void shouldEvictTheLeastRecentlyUsedMirrorsWhenTheVolumeNearsItsSize() throws Exception {
        mirror(OLDEST, BLOCK, 1);
        mirror(MIDDLE, BLOCK, 2);
        mirror(NEWEST, BLOCK, 3);
        Path checkout = write(fabric.resolve("jobs/1/job/attempt/checkout"), 50);

        var retention = retention();
        try {
            assertThat(retention.evictLeastRecentlyUsedMirrors()).isEqualTo(1);

            assertThat(inventory().localRepositories()).containsExactlyInAnyOrder(MIDDLE, NEWEST);
            assertThat(checkout).exists();
            assertThat(meters.get("git.mirror.evictions")
                            .tag("cause", "volume")
                            .counter()
                            .count())
                    .isEqualTo(1);
            assertThat(meters.get("git.cache.bytes").gauge().value()).isLessThanOrEqualTo(VOLUME * 0.8);
            assertThat(meters.get("git.cache.limit.bytes").gauge().value()).isEqualTo(VOLUME);
        } finally {
            // Micrometer holds a gauge's state by weak reference, and the retention owns that state.
            Reference.reachabilityFence(retention);
        }
    }

    /**
     * As on November 30: the volume had room, but the node's disk fell toward the kubelet's eviction threshold, and the
     * kubelet evicted the only server. The least recently used mirror goes first, so the node keeps its free share.
     */
    @Test
    void shouldEvictTheLeastRecentlyUsedMirrorWhenTheNodeRunsLowThoughTheVolumeHasRoom() throws Exception {
        mirror(OLDEST, BLOCK, 1);
        mirror(MIDDLE, BLOCK, 2);
        mirror(NEWEST, BLOCK, 3);
        // 100 blocks on the node, half a block short of the 20 that it keeps free.
        var lowNode = (GitMirrorRetention.NodeDisk)
                path -> new GitMirrorRetention.NodeDisk.Space(100L * BLOCK, 19L * BLOCK + BLOCK / 2);

        assertThat(retentionOf(VOLUME * 4, lowNode).evictLeastRecentlyUsedMirrors())
                .isEqualTo(1);

        assertThat(inventory().localRepositories()).containsExactlyInAnyOrder(MIDDLE, NEWEST);
        assertThat(meters.get("git.mirror.evictions")
                        .tag("cause", "node")
                        .counter()
                        .count())
                .as("the volume had room, so the node's disk is the cause")
                .isEqualTo(1);
        assertThat(meters.get("git.mirror.evictions")
                        .tag("cause", "volume")
                        .counter()
                        .count())
                .isZero();
    }

    /** A node that cannot report its disk leaves the volume's own budget in charge, as before. */
    @Test
    void shouldKeepEveryMirrorWhenTheNodeDiskCannotBeReadAndTheVolumeHasRoom() throws Exception {
        mirror(OLDEST, BLOCK, 1);
        mirror(MIDDLE, BLOCK, 2);
        var unreadable = (GitMirrorRetention.NodeDisk) path -> {
            throw new IOException("statfs failed");
        };

        assertThat(retentionOf(VOLUME * 4, unreadable).evictLeastRecentlyUsedMirrors())
                .isZero();

        assertThat(inventory().localRepositories()).containsExactlyInAnyOrder(OLDEST, MIDDLE);
    }

    @Test
    void shouldKeepEveryMirrorWhileTheVolumeHasRoom() throws Exception {
        mirror(OLDEST, 1, 1);
        mirror(MIDDLE, 1, 2);

        assertThat(retentionOf(VOLUME * 4).evictLeastRecentlyUsedMirrors()).isZero();

        assertThat(inventory().localRepositories()).containsExactlyInAnyOrder(OLDEST, MIDDLE);
    }

    /** Evicting a mirror that was fetched moments ago would fail its capture, and it would only be fetched again. */
    @Test
    void shouldKeepAMirrorThatACaptureFetchedMomentsAgoWhenTheVolumeStaysFull() throws Exception {
        mirror(OLDEST, 3 * BLOCK, Instant.now().getEpochSecond());

        var retention = retention();
        try {
            assertThat(retention.evictLeastRecentlyUsedMirrors()).isZero();

            assertThat(inventory().localRepositories()).containsExactly(OLDEST);
            assertThat(meters.get("git.cache.bytes").gauge().value()).isGreaterThan(VOLUME * 0.8);
        } finally {
            // Micrometer holds a gauge's state by weak reference, and the retention owns that state.
            Reference.reachabilityFence(retention);
        }
    }

    /** A fetch that ends while eviction waits for the lock makes the mirror used; eviction must see that under it. */
    @Test
    void shouldKeepAMirrorThatACaptureFetchedWhileEvictionWaitedForItsLock() throws Exception {
        mirror(OLDEST, BLOCK, 1);
        mirror(MIDDLE, BLOCK, Instant.now().getEpochSecond());
        mirror(NEWEST, BLOCK, Instant.now().getEpochSecond());
        var fetching = new CountDownLatch(1);
        var capture = CompletableFuture.runAsync(() -> locks.withWriteLock(OLDEST, () -> {
            fetching.countDown();
            try {
                Thread.sleep(500); // NOPMD - holds the lock on purpose
                Files.setLastModifiedTime(mirrorPath(OLDEST), FileTime.from(Instant.now()));
            } catch (InterruptedException | IOException e) {
                throw new IllegalStateException(e);
            }
            return null;
        }));
        assertThat(fetching.await(30, TimeUnit.SECONDS)).isTrue();

        assertThat(retention().evictLeastRecentlyUsedMirrors()).isZero();

        capture.join();
        assertThat(inventory().localRepositories()).contains(OLDEST);
    }

    /** A capture that reads a mirror finishes, so the next mirror goes in its place. */
    @Test
    void shouldPassOverAMirrorThatACaptureHolds() throws Exception {
        mirror(OLDEST, BLOCK, 1);
        mirror(MIDDLE, BLOCK, 2);
        mirror(NEWEST, BLOCK, 3);
        var holding = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var capture = CompletableFuture.runAsync(() -> locks.withReadLock(OLDEST, () -> {
            holding.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertThat(holding.await(30, TimeUnit.SECONDS)).isTrue();

        try {
            assertThat(retention().evictLeastRecentlyUsedMirrors()).isEqualTo(1);
        } finally {
            release.countDown();
            capture.join();
        }

        assertThat(inventory().localRepositories()).containsExactlyInAnyOrder(OLDEST, NEWEST);
    }

    @Test
    void checksRetentionInEachMirrorsOrganizationAndWorkspace() throws IOException {
        mirror(OLDEST, 1, 1);
        mirror(NEWEST, 1, 2);
        var organizations = mock(OrganizationJobs.class);
        var workspaces = mock(Workspaces.class);
        var first = new OrganizationContext(11, "first.example", true);
        var second = new OrganizationContext(22, "second.example", false);
        when(organizations.all()).thenReturn(List.of(first, second));
        when(workspaces.allIds())
                .thenAnswer(call -> OrganizationJobs.requireCurrent().equals(first) ? List.of(1L) : List.of(2L));
        when(monitors.removalRepositoryIds(1L, null)).thenAnswer(call -> {
            assertThat(OrganizationJobs.requireCurrent()).isEqualTo(first);
            assertThat(OrganizationJobs.currentWorkspace()).contains(1L);
            return List.of(1L);
        });
        when(monitors.removalRepositoryIds(2L, null)).thenReturn(List.of());
        when(items.holdsRepository(2L, 3L)).thenAnswer(call -> {
            assertThat(OrganizationJobs.requireCurrent()).isEqualTo(second);
            assertThat(OrganizationJobs.currentWorkspace()).contains(2L);
            return false;
        });
        assertThat(retention().removeUnretainedMirrors(organizations, workspaces::allIds))
                .isOne();
        assertThat(inventory().localRepositories()).containsExactly(OLDEST);
    }

    private GitMirrorRetention retention() {
        return retentionOf(VOLUME);
    }

    private GitMirrorRetention retentionOf(long volume) {
        return retentionOf(volume, ROOMY_NODE);
    }

    private GitMirrorRetention retentionOf(long volume, GitMirrorRetention.NodeDisk node) {
        return new GitMirrorRetention(
                manager(),
                locks,
                new FabricLayout(fabric.toString()),
                monitors,
                items,
                properties(volume),
                meters,
                node);
    }

    /** The mirrors on the volume, read with meters of their own, so that the asserted meters stay those of the pass. */
    private GitMirrorRetention inventory() {
        return new GitMirrorRetention(
                manager(),
                locks,
                new FabricLayout(fabric.toString()),
                monitors,
                items,
                properties(VOLUME),
                new SimpleMeterRegistry(),
                ROOMY_NODE);
    }

    private GitRepositoryManager manager() {
        return new GitRepositoryManager(
                properties(VOLUME),
                locks,
                new FabricLayout(fabric.toString()),
                GitTransportFixtures.guarded(),
                new SimpleMeterRegistry());
    }

    private static GitRepositoryProperties properties(long volume) {
        return new GitRepositoryProperties(true, 1, 1024, volume);
    }

    private void mirror(RepositoryKey repository, int bytes, long lastUsedSecond) throws IOException {
        Path mirror = mirrorPath(repository);
        write(mirror.resolve("objects/pack/pack-1.pack"), bytes);
        Files.setLastModifiedTime(mirror, FileTime.from(Instant.ofEpochSecond(lastUsedSecond)));
    }

    private Path mirrorPath(RepositoryKey repository) {
        return fabric.resolve("mirrors")
                .resolve(Long.toString(repository.workspaceId()))
                .resolve(repository.repositoryId() + ".git");
    }

    private static Path write(Path file, int bytes) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.write(file, new byte[bytes]);
    }
}
