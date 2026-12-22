package de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.status;

import static de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.connections.api.SourceConnectionFixtures.withState;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionHookQueries;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection.Health;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabRateLimitTracker;
import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmResourceCountReader;
import de.tum.cit.aet.hephaestus.work.scm.sync.status.ScmResourceCountReader.ScmResourceCounts;
import de.tum.cit.aet.hephaestus.work.spi.BackfillSummary;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.work.spi.SyncResourceCount;
import de.tum.cit.aet.hephaestus.work.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties.BackfillProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryMonitors;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

@Tag("unit")
class GitLabConnectionSyncStateProviderTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 7L;
    private static final long CONNECTION_ID = 70L;
    private static final Clock NOON = Clock.fixed(Instant.parse("2026-07-01T12:00:00Z"), ZoneOffset.UTC);

    /** {@code localTime} in the zone the server schedules in. */
    private static Instant scheduled(String localTime) {
        return LocalDateTime.parse(localTime).atZone(ZoneId.systemDefault()).toInstant();
    }

    private static final String SERVER = "https://gitlab.com";

    @Mock
    private SourceConnections sources;

    @Mock
    private ConnectionHookQueries hooks;

    @Mock
    private ObjectProvider<GitLabRateLimitTracker> rateLimitTrackerProvider;

    @Mock
    private GitLabRateLimitTracker rateLimitTracker;

    @Mock
    private WorkspaceRepositoryMonitors monitors;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private ScmResourceCountReader countReader;

    private GitLabConnectionSyncStateProvider provider;
    private SyncSchedulerProperties syncProps;
    private IntegrationRef ref;

    @BeforeEach
    void setUp() {
        syncProps = new SyncSchedulerProperties(
                true,
                7,
                "0 0 3 * * *",
                15,
                new SyncSchedulerProperties.BackfillProperties(false, 50, 100, 60),
                new SyncSchedulerProperties.FilterProperties(Set.of(), Set.of()));
        provider = provider(syncProps, NOON);
        ref = new IntegrationRef(IntegrationKind.GITLAB, WORKSPACE_ID, "gitlab.com:1", CONNECTION_ID);
        lenient().when(rateLimitTrackerProvider.getIfAvailable()).thenReturn(rateLimitTracker);
    }

    private GitLabConnectionSyncStateProvider provider(SyncSchedulerProperties properties, Clock clock) {
        return new GitLabConnectionSyncStateProvider(
                sources,
                hooks,
                rateLimitTrackerProvider,
                properties,
                monitors,
                repositoryRepository,
                countReader,
                clock);
    }

    @Nested
    class Describe {

        @Test
        void shouldReportWebhookRegisteredWhenIdPresent() {
            when(hooks.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(ConnectionHookFixtures.groupHook(99L, null));
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(source(false)));

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.webhookRegistered()).isTrue();
        }

        @Test
        void shouldDegradeARegisteredConnectionWhenDeliveryFails() {
            when(hooks.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(ConnectionHookFixtures.groupHook(99L, null));
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(source(true)));
            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);
            assertThat(details.webhookRegistered()).isTrue();
            assertThat(details.vendorHealthDegraded()).isTrue();
        }

        @Test
        void shouldReportWebhookNotRegisteredWhenIdAbsent() {
            when(hooks.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(HookSet.NONE);
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(source(false)));

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.webhookRegistered()).isFalse();
        }

        @Test
        void shouldReportUnknownWebhookWhenNoActiveConfig() {
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.webhookRegistered()).isNull();
        }

        @Test
        void shouldReportRateLimitSnapshotFromTracker() {
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            RateLimitSnapshot snapshot =
                    new RateLimitSnapshot(100, 42, Instant.now().plusSeconds(30), Instant.now(), null);
            when(rateLimitTracker.snapshot(WORKSPACE_ID)).thenReturn(snapshot);

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.rateLimit()).isEqualTo(snapshot);
        }

        @Test
        void shouldReportNullRateLimitWhenTrackerUnavailable() {
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            when(rateLimitTrackerProvider.getIfAvailable()).thenReturn(null);

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.rateLimit()).isNull();
        }

        @Test
        void shouldReportTheCronsNextRunAfterTheClock() {
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            Clock clock = Clock.fixed(scheduled("2026-10-24T03:34"), ZoneOffset.UTC);

            Instant next =
                    provider(syncProps, clock).describe(ref, CONNECTION_ID).nextScheduledSyncAt();

            assertThat(next).isEqualTo(scheduled("2026-10-25T03:00"));
        }

        @Test
        void shouldYieldNullNextScheduledSyncAtForAnInvalidCron() {
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            GitLabConnectionSyncStateProvider brokenCron = provider(
                    new SyncSchedulerProperties(
                            true,
                            7,
                            "not a cron",
                            15,
                            new SyncSchedulerProperties.BackfillProperties(false, 50, 100, 60),
                            new SyncSchedulerProperties.FilterProperties(Set.of(), Set.of())),
                    NOON);

            assertThat(brokenCron.describe(ref, CONNECTION_ID).nextScheduledSyncAt())
                    .isNull();
        }

        @Test
        void shouldComputeSyncIntervalFromCron() {
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            // Without the cadence a "last synced 4h ago" reading is unjudgeable — callers cannot tell
            // stale from on-schedule. The configured cron fires daily, so the cadence is 24h.
            assertThat(details.syncInterval()).isEqualTo(Duration.ofHours(24));
        }

        @Test
        void shouldNeverReportVendorHealthDegraded() {
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            // GitLab has no independent vendor-health signal (unlike GitHub App suspension), so this
            // stays false — the connection is only DEGRADED via a failed job or errored resource.
            assertThat(details.vendorHealthDegraded()).isFalse();
        }

        @Test
        void shouldReportBackfillDisabledWhenScheduledBackfillOff() {
            // The default scheduler props (setUp) leave backfill disabled — parity with GitHub, which
            // reports "DISABLED" for the scheduled-backfill diagnostic when the flag is off.
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.backfill()).isEqualTo(new BackfillSummary("DISABLED", null));
        }

        @Test
        void shouldReportBackfillNotStartedWhenEnabledButNoMonitoredRepos() {
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            when(monitors.monitors(WORKSPACE_ID)).thenReturn(List.of());

            ConnectionSyncDetails details = backfillEnabledProvider().describe(ref, CONNECTION_ID);

            assertNotNull(details.backfill());
            assertThat(details.backfill().state()).isEqualTo("NOT_STARTED");
            assertThat(details.backfill().percent()).isNull();
        }

        @Test
        void shouldReportBackfillCompleteWithFullPercentWhenAllReposDone() {
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            RepositoryToMonitor rtm = monitor(1L, "group/done-repo");
            rtm.setIssueBackfillHighWaterMark(100);
            rtm.setIssueBackfillCheckpoint(0);
            rtm.setPullRequestBackfillHighWaterMark(0);
            rtm.setPullRequestBackfillCheckpoint(0);
            when(monitors.monitors(WORKSPACE_ID)).thenReturn(List.of(rtm));

            ConnectionSyncDetails details = backfillEnabledProvider().describe(ref, CONNECTION_ID);

            assertNotNull(details.backfill());
            assertThat(details.backfill().state()).isEqualTo("COMPLETE");
            assertThat(details.backfill().percent()).isEqualTo(100);
        }

        @Test
        void shouldReportBackfillInProgressWithCoarsePercentWhenPartiallyDone() {
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            RepositoryToMonitor rtm = monitor(2L, "group/partial-repo");
            // High-water-mark 100, checkpoint (lowest IID still to reach) at 25 → 75 of 100 done.
            rtm.setIssueBackfillHighWaterMark(100);
            rtm.setIssueBackfillCheckpoint(25);
            rtm.setPullRequestBackfillHighWaterMark(0);
            rtm.setPullRequestBackfillCheckpoint(0);
            when(monitors.monitors(WORKSPACE_ID)).thenReturn(List.of(rtm));

            ConnectionSyncDetails details = backfillEnabledProvider().describe(ref, CONNECTION_ID);

            assertNotNull(details.backfill());
            assertThat(details.backfill().state()).isEqualTo("IN_PROGRESS");
            assertThat(details.backfill().percent()).isEqualTo(75);
        }

        private GitLabConnectionSyncStateProvider backfillEnabledProvider() {
            return provider(
                    new SyncSchedulerProperties(
                            true, 7, "0 0 3 * * *", 15, new BackfillProperties(true, 50, 100, 60), null),
                    NOON);
        }

        private RepositoryToMonitor monitor(long id, String nameWithOwner) {
            RepositoryToMonitor m = new RepositoryToMonitor();
            ReflectionTestUtils.setField(m, "id", id);
            m.setNameWithOwner(nameWithOwner);
            m.setNativeId(id);
            return m;
        }

        @Test
        void shouldReportARefusedCredential() {
            when(hooks.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(HookSet.NONE);
            when(sources.find(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(Optional.of(gitLab(CONNECTION_ID, 1L, SERVER, new Health(true, false, false))));

            assertThat(provider.describe(ref, CONNECTION_ID).vendorHealthDegraded())
                    .isTrue();
        }

        @Test
        void shouldNotReportTheWebhookThatADisconnectedConnectionStillNames() {
            var ended = withState(
                    gitLab(CONNECTION_ID, 1L, SERVER, new Health(false, false, true)), IntegrationState.UNINSTALLED);
            when(sources.find(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(ended));

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.webhookRegistered()).isNull();
            assertThat(details.vendorHealthDegraded()).isFalse();
        }

        private SourceConnection source(boolean failed) {
            return gitLab(CONNECTION_ID, 1L, SERVER, new Health(false, false, failed));
        }
    }

    @Nested
    class Resources {

        @Test
        void shouldReturnEmptyWhenNoMonitors() {
            when(monitors.monitors(WORKSPACE_ID)).thenReturn(List.of());

            List<SyncResourceState> resources = provider.resources(ref, CONNECTION_ID);

            assertThat(resources).isEmpty();
        }

        @Test
        void shouldMapSyncedRepositoryWithItemCount() {
            RepositoryToMonitor monitor = monitor(1L, "group/synced-repo");
            monitor.setHistoricalBackfillSyncError("Historical issue backfill aborted");
            when(monitors.monitors(WORKSPACE_ID)).thenReturn(List.of(monitor));

            Repository repo = new Repository();
            ReflectionTestUtils.setField(repo, "id", 500L);
            repo.setNameWithOwner("group/synced-repo");
            Instant syncedAt = Instant.now().minusSeconds(60);
            repo.setLastSyncAt(syncedAt);
            when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID)).thenReturn(List.of(repo));

            // Headline itemCount is issues + merge requests: 9 + 3 = 12.
            when(countReader.countsByRepositoryId(List.of(500L)))
                    .thenReturn(Map.of(500L, new ScmResourceCounts(9, 3, 0, 0, 0, 0)));

            List<SyncResourceState> resources = provider.resources(ref, CONNECTION_ID);

            assertThat(resources).hasSize(1);
            SyncResourceState resource = resources.get(0);
            assertThat(resource.id()).isEqualTo(1L);
            assertThat(resource.externalId()).isEqualTo("group/synced-repo");
            assertThat(resource.type()).isEqualTo(SyncResourceState.Type.REPOSITORY);
            assertThat(resource.state()).isEqualTo("SYNCED");
            assertThat(resource.lastSyncedAt()).isEqualTo(syncedAt);
            assertThat(resource.itemCount()).isEqualTo(12L);
            assertThat(resource.lastError()).isEqualTo("Historical issue backfill aborted");
        }

        @Test
        void shouldMapUnsyncedRepositoryAsPendingWithNullItemCount() {
            RepositoryToMonitor monitor = monitor(2L, "group/new-repo");
            when(monitors.monitors(WORKSPACE_ID)).thenReturn(List.of(monitor));
            when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID)).thenReturn(List.of());

            List<SyncResourceState> resources = provider.resources(ref, CONNECTION_ID);

            assertThat(resources).hasSize(1);
            SyncResourceState resource = resources.get(0);
            assertThat(resource.state()).isEqualTo("PENDING");
            assertThat(resource.lastSyncedAt()).isNull();
            assertThat(resource.itemCount()).isNull();
        }

        @Test
        void shouldDefaultItemCountToZeroWhenRepositoryHasNoIssuesOrMrs() {
            RepositoryToMonitor monitor = monitor(3L, "group/empty-repo");
            when(monitors.monitors(WORKSPACE_ID)).thenReturn(List.of(monitor));

            Repository repo = new Repository();
            ReflectionTestUtils.setField(repo, "id", 501L);
            repo.setNameWithOwner("group/empty-repo");
            repo.setLastSyncAt(Instant.now());
            when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID)).thenReturn(List.of(repo));
            // No rows at all for the repository: it is absent from the lookup entirely.
            when(countReader.countsByRepositoryId(List.of(501L))).thenReturn(Map.of());

            List<SyncResourceState> resources = provider.resources(ref, CONNECTION_ID);

            assertThat(resources.get(0).itemCount()).isEqualTo(0L);
        }

        @Test
        void shouldReportAllSixEntityClassesWithCountsRollingUpToItemCount() {
            RepositoryToMonitor monitor = monitor(4L, "group/full-repo");
            when(monitors.monitors(WORKSPACE_ID)).thenReturn(List.of(monitor));

            Repository repo = new Repository();
            ReflectionTestUtils.setField(repo, "id", 502L);
            repo.setNameWithOwner("group/full-repo");
            repo.setLastSyncAt(Instant.now());
            when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID)).thenReturn(List.of(repo));
            when(countReader.countsByRepositoryId(List.of(502L)))
                    .thenReturn(Map.of(502L, new ScmResourceCounts(9, 3, 13, 14, 15, 16)));

            List<SyncResourceState> resources = provider.resources(ref, CONNECTION_ID);

            SyncResourceState resource = resources.get(0);
            assertThat(resource.counts())
                    .extracting(SyncResourceCount::key, SyncResourceCount::count)
                    .containsExactly(
                            tuple("issues", 9L),
                            tuple("pullRequests", 3L),
                            tuple("issueComments", 13L),
                            tuple("reviews", 14L),
                            tuple("reviewComments", 15L),
                            tuple("commits", 16L));
            // Headline is issues + merge requests only; the notes/commit counts must not leak in.
            assertThat(resource.itemCount()).isEqualTo(12L);
        }

        @Test
        void shouldReportThePerClassWatermarksGitlabPersistsAndNoOthers() {
            RepositoryToMonitor monitor = monitor(5L, "group/honest-repo");
            // GitLabRepositorySync's updateSyncTimestamp calls write these two columns on every completed
            // phase, keyed by this monitor row — so the provider must read them rather than discard them.
            monitor.setIssuesSyncedAt(Instant.parse("2026-07-10T03:00:00Z"));
            monitor.setPullRequestsSyncedAt(Instant.parse("2026-07-14T03:00:00Z"));
            when(monitors.monitors(WORKSPACE_ID)).thenReturn(List.of(monitor));

            Repository repo = new Repository();
            ReflectionTestUtils.setField(repo, "id", 503L);
            repo.setNameWithOwner("group/honest-repo");
            Instant repoSyncedAt = Instant.parse("2026-07-15T03:00:00Z");
            repo.setLastSyncAt(repoSyncedAt);
            when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID)).thenReturn(List.of(repo));
            when(countReader.countsByRepositoryId(List.of(503L)))
                    .thenReturn(Map.of(503L, new ScmResourceCounts(9, 3, 13, 14, 15, 16)));

            List<SyncResourceState> resources = provider.resources(ref, CONNECTION_ID);
            SyncResourceState resource = resources.get(0);

            // Row level reports the most recent watermark of any kind — here the repository-wide one.
            assertThat(resource.lastSyncedAt()).isEqualTo(repoSyncedAt);

            // Issues and pull requests each carry their OWN persisted watermark, reported per class
            // rather than collapsed into lastSyncedAt above — that collapse is what would hide
            // "pull requests are fresh but issues stalled four days ago" behind the newest sibling.
            assertThat(resource.counts()).hasSize(6);
            assertThat(resource.counts().get(0).lastSyncedAt()).isEqualTo(Instant.parse("2026-07-10T03:00:00Z"));
            assertThat(resource.counts().get(1).lastSyncedAt()).isEqualTo(Instant.parse("2026-07-14T03:00:00Z"));

            // The nested classes have no independent sync phase and therefore no watermark column of
            // their own. They stay null — "not tracked" — rather than borrowing a sibling's timestamp
            // and asserting a per-class freshness nobody measured.
            assertThat(resource.counts().subList(2, 6))
                    .allSatisfy(count -> assertThat(count.lastSyncedAt()).isNull());
        }

        private RepositoryToMonitor monitor(long id, String nameWithOwner) {
            RepositoryToMonitor monitor = new RepositoryToMonitor();
            ReflectionTestUtils.setField(monitor, "id", id);
            monitor.setNameWithOwner(nameWithOwner);
            monitor.setNativeId(id);
            return monitor;
        }
    }
}
