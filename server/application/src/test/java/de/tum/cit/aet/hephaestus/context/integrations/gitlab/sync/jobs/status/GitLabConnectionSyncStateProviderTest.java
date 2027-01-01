package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.status;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BackfillSummary;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceCount;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties.BackfillProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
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
    private ActiveConnections sources;

    @Mock
    private ConnectionStatus connectionStatus;

    @Mock
    private GitLabCalls gitlab;

    @Mock
    private ConnectedProjectRepository connected;

    @Mock
    private ProjectCountsRepository counts;

    private GitLabConnectionSyncStateProvider provider;
    private SyncSchedulerProperties syncProps;
    private WorkspaceConnectionRef ref;

    @BeforeEach
    void setUp() {
        syncProps = new SyncSchedulerProperties(
                7,
                "0 0 3 * * *",
                15,
                new SyncSchedulerProperties.BackfillProperties(false, 50, 100, 60),
                new SyncSchedulerProperties.FilterProperties(Set.of()));
        provider = provider(syncProps, NOON);
        ref = new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "gitlab.com:1", CONNECTION_ID);
    }

    private GitLabConnectionSyncStateProvider provider(SyncSchedulerProperties properties, Clock clock) {
        return new GitLabConnectionSyncStateProvider(
                sources, connectionStatus, gitlab, properties, connected, counts, clock);
    }

    @Nested
    class Describe {

        @Test
        void shouldReportWebhookRegisteredWhenIdPresent() {
            when(connectionStatus.hasWebhook(WORKSPACE_ID, CONNECTION_ID)).thenReturn(true);
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(source()));

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.webhookRegistered()).isTrue();
        }

        @Test
        void shouldReportWebhookNotRegisteredWhenIdAbsent() {
            when(connectionStatus.hasWebhook(WORKSPACE_ID, CONNECTION_ID)).thenReturn(false);
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(source()));

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.webhookRegistered()).isFalse();
        }

        @Test
        void shouldReportUnknownWebhookWhenNoActiveConfig() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.webhookRegistered()).isNull();
        }

        @Test
        void shouldReportUntilWhenGitLabLimitsTheToken() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(source()));
            when(connectionStatus.hasWebhook(WORKSPACE_ID, CONNECTION_ID)).thenReturn(false);
            RateLimitSnapshot snapshot =
                    new RateLimitSnapshot(100, 42, Instant.now().plusSeconds(30), Instant.now(), null);
            when(gitlab.limitOf(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(snapshot));

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.rateLimit()).isEqualTo(snapshot);
        }

        @Test
        void shouldReportNoRateLimitWhenGitLabNamedNone() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(source()));
            when(connectionStatus.hasWebhook(WORKSPACE_ID, CONNECTION_ID)).thenReturn(false);
            when(gitlab.limitOf(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.rateLimit()).isNull();
        }

        @Test
        void shouldReportTheCronsNextRunAfterTheClock() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            Clock clock = Clock.fixed(scheduled("2026-10-24T03:34"), ZoneOffset.UTC);

            Instant next =
                    provider(syncProps, clock).describe(ref, CONNECTION_ID).nextScheduledSyncAt();

            assertThat(next).isEqualTo(scheduled("2026-10-25T03:00"));
        }

        @Test
        void shouldYieldNullNextScheduledSyncAtForAnInvalidCron() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            GitLabConnectionSyncStateProvider brokenCron = provider(
                    new SyncSchedulerProperties(
                            7,
                            "not a cron",
                            15,
                            new SyncSchedulerProperties.BackfillProperties(false, 50, 100, 60),
                            new SyncSchedulerProperties.FilterProperties(Set.of())),
                    NOON);

            assertThat(brokenCron.describe(ref, CONNECTION_ID).nextScheduledSyncAt())
                    .isNull();
        }

        @Test
        void shouldComputeSyncIntervalFromCron() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            // Without the cadence a "last synced 4h ago" reading is unjudgeable — callers cannot tell
            // stale from on-schedule. The configured cron fires daily, so the cadence is 24h.
            assertThat(details.syncInterval()).isEqualTo(Duration.ofHours(24));
        }

        @Test
        void shouldNeverReportVendorHealthDegraded() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            // GitLab has no independent vendor-health signal (unlike GitHub App suspension), so this
            // stays false — the connection is only DEGRADED via a failed job or errored resource.
            assertThat(details.vendorHealthDegraded()).isFalse();
        }

        @Test
        void shouldReportBackfillDisabledWhenScheduledBackfillOff() {
            // The default scheduler props (setUp) leave backfill disabled — parity with GitHub, which
            // reports "DISABLED" for the scheduled-backfill diagnostic when the flag is off.
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());

            ConnectionSyncDetails details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.backfill()).isEqualTo(new BackfillSummary("DISABLED", null));
        }

        @Test
        void shouldReportBackfillNotStartedWhenEnabledButNoMonitoredRepos() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            when(connected.findAllByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of());

            ConnectionSyncDetails details = backfillEnabledProvider().describe(ref, CONNECTION_ID);

            assertNotNull(details.backfill());
            assertThat(details.backfill().state()).isEqualTo("NOT_STARTED");
            assertThat(details.backfill().percent()).isNull();
        }

        @Test
        void shouldReportBackfillCompleteWithFullPercentWhenAllReposDone() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            ConnectedProject rtm = monitor(1L, "group/done-repo");
            rtm.setIssueBackfillHighWaterMark(100);
            rtm.setIssueBackfillCheckpoint(0);
            rtm.setMergeRequestBackfillHighWaterMark(0);
            rtm.setMergeRequestBackfillCheckpoint(0);
            when(connected.findAllByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(rtm));

            ConnectionSyncDetails details = backfillEnabledProvider().describe(ref, CONNECTION_ID);

            assertNotNull(details.backfill());
            assertThat(details.backfill().state()).isEqualTo("COMPLETE");
            assertThat(details.backfill().percent()).isEqualTo(100);
        }

        @Test
        void shouldReportBackfillInProgressWithCoarsePercentWhenPartiallyDone() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.empty());
            ConnectedProject rtm = monitor(2L, "group/partial-repo");
            // High-water-mark 100, checkpoint (lowest IID still to reach) at 25 → 75 of 100 done.
            rtm.setIssueBackfillHighWaterMark(100);
            rtm.setIssueBackfillCheckpoint(25);
            rtm.setMergeRequestBackfillHighWaterMark(0);
            rtm.setMergeRequestBackfillCheckpoint(0);
            when(connected.findAllByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(rtm));

            ConnectionSyncDetails details = backfillEnabledProvider().describe(ref, CONNECTION_ID);

            assertNotNull(details.backfill());
            assertThat(details.backfill().state()).isEqualTo("IN_PROGRESS");
            assertThat(details.backfill().percent()).isEqualTo(75);
        }

        private GitLabConnectionSyncStateProvider backfillEnabledProvider() {
            return provider(
                    new SyncSchedulerProperties(7, "0 0 3 * * *", 15, new BackfillProperties(true, 50, 100, 60), null),
                    NOON);
        }

        private ConnectedProject monitor(long id, String path) {
            ConnectedProject m = new ConnectedProject();
            m.setConnectionId(CONNECTION_ID);
            ReflectionTestUtils.setField(m, "id", id);
            m.setPathWithNamespace(path);
            m.setNativeId(id);
            return m;
        }

        @Test
        void shouldReportNoWebhookAndNoRateLimitOfAConnectionThatAnotherReplaced() {
            var replacement = gitLab(CONNECTION_ID + 1, 1L, SERVER);
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(replacement));

            var details = provider.describe(ref, CONNECTION_ID);

            assertThat(details.webhookRegistered()).isNull();
            assertThat(details.rateLimit()).isNull();
            verifyNoInteractions(gitlab);
        }

        private ActiveConnection source() {
            return gitLab(CONNECTION_ID, 1L, SERVER);
        }
    }

    @Nested
    class Resources {

        @Test
        void shouldReturnEmptyWhenNoMonitors() {
            when(connected.findAllByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of());

            List<SyncResourceState> resources = provider.resources(ref, CONNECTION_ID);

            assertThat(resources).isEmpty();
        }

        @Test
        void shouldMapSyncedRepositoryWithItemCount() {
            ConnectedProject monitor = monitor(1L, "group/synced-repo");
            monitor.setHistoricalBackfillSyncError("Historical issue backfill aborted");
            when(connected.findAllByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(monitor));

            Project repo = new Project();
            repo.setNativeId(1L);
            ReflectionTestUtils.setField(repo, "id", 500L);
            repo.setPathWithNamespace("group/synced-repo");
            Instant syncedAt = Instant.now().minusSeconds(60);
            repo.setLastSyncAt(syncedAt);
            when(connected.findProjects(WORKSPACE_ID, CONNECTION_ID)).thenReturn(List.of(repo));

            // Headline itemCount is issues + merge requests: 9 + 3 = 12.
            when(counts.count(new Long[] {500L}))
                    .thenReturn(List.of(new ProjectCountsRepository.Stored(500L, 9, 3, 0, 0, 0, 0)));

            List<SyncResourceState> resources = provider.resources(ref, CONNECTION_ID);

            assertThat(resources).hasSize(1);
            SyncResourceState resource = resources.get(0);
            assertThat(resource.id()).isEqualTo("1");
            assertThat(resource.externalId()).isEqualTo("group/synced-repo");
            assertThat(resource.type()).isEqualTo(SyncResourceState.Type.REPOSITORY);
            assertThat(resource.state()).isEqualTo("SYNCED");
            assertThat(resource.lastSyncedAt()).isEqualTo(syncedAt);
            assertThat(resource.itemCount()).isEqualTo(12L);
            assertThat(resource.lastError()).isEqualTo("Historical issue backfill aborted");
        }

        @Test
        void shouldMapUnsyncedRepositoryAsPendingWithNullItemCount() {
            ConnectedProject monitor = monitor(2L, "group/new-repo");
            when(connected.findAllByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(monitor));
            when(connected.findProjects(WORKSPACE_ID, CONNECTION_ID)).thenReturn(List.of());

            List<SyncResourceState> resources = provider.resources(ref, CONNECTION_ID);

            assertThat(resources).hasSize(1);
            SyncResourceState resource = resources.get(0);
            assertThat(resource.state()).isEqualTo("PENDING");
            assertThat(resource.lastSyncedAt()).isNull();
            assertThat(resource.itemCount()).isNull();
        }

        @Test
        void shouldDefaultItemCountToZeroWhenRepositoryHasNoIssuesOrMrs() {
            ConnectedProject monitor = monitor(3L, "group/empty-repo");
            when(connected.findAllByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(monitor));

            Project repo = new Project();
            repo.setNativeId(3L);
            ReflectionTestUtils.setField(repo, "id", 501L);
            repo.setPathWithNamespace("group/empty-repo");
            repo.setLastSyncAt(Instant.now());
            when(connected.findProjects(WORKSPACE_ID, CONNECTION_ID)).thenReturn(List.of(repo));
            // No rows at all for the repository: it is absent from the lookup entirely.
            when(counts.count(new Long[] {501L})).thenReturn(List.of());

            List<SyncResourceState> resources = provider.resources(ref, CONNECTION_ID);

            assertThat(resources.get(0).itemCount()).isEqualTo(0L);
        }

        @Test
        void shouldReportAllSixEntityClassesWithCountsRollingUpToItemCount() {
            ConnectedProject monitor = monitor(4L, "group/full-repo");
            when(connected.findAllByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(monitor));

            Project repo = new Project();
            repo.setNativeId(4L);
            ReflectionTestUtils.setField(repo, "id", 502L);
            repo.setPathWithNamespace("group/full-repo");
            repo.setLastSyncAt(Instant.now());
            when(connected.findProjects(WORKSPACE_ID, CONNECTION_ID)).thenReturn(List.of(repo));
            when(counts.count(new Long[] {502L}))
                    .thenReturn(List.of(new ProjectCountsRepository.Stored(502L, 9, 3, 13, 14, 15, 16)));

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
            ConnectedProject monitor = monitor(5L, "group/honest-repo");
            // GitLabRepositorySync's updateSyncTimestamp calls write these two columns on every completed
            // phase, keyed by this monitor row — so the provider must read them rather than discard them.
            monitor.setIssuesSyncedAt(Instant.parse("2026-07-10T03:00:00Z"));
            monitor.setMergeRequestsSyncedAt(Instant.parse("2026-07-14T03:00:00Z"));
            when(connected.findAllByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(monitor));

            Project repo = new Project();
            repo.setNativeId(5L);
            ReflectionTestUtils.setField(repo, "id", 503L);
            repo.setPathWithNamespace("group/honest-repo");
            Instant repoSyncedAt = Instant.parse("2026-07-15T03:00:00Z");
            repo.setLastSyncAt(repoSyncedAt);
            when(connected.findProjects(WORKSPACE_ID, CONNECTION_ID)).thenReturn(List.of(repo));
            when(counts.count(new Long[] {503L}))
                    .thenReturn(List.of(new ProjectCountsRepository.Stored(503L, 9, 3, 13, 14, 15, 16)));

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

        private ConnectedProject monitor(long id, String path) {
            ConnectedProject monitor = new ConnectedProject();
            monitor.setConnectionId(CONNECTION_ID);
            ReflectionTestUtils.setField(monitor, "id", id);
            monitor.setPathWithNamespace(path);
            monitor.setNativeId(id);
            return monitor;
        }
    }
}
