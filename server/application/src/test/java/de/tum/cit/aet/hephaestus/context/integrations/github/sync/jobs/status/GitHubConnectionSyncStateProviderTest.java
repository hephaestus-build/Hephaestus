package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubToken;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.recorded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.sync.status.ScmResourceCounts;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BackfillSummary;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceCount;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties.BackfillProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties.FilterProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitHubConnectionSyncStateProviderTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;
    private static final long CONNECTION_ID = 10L;
    private static final long INSTALLATION_ID = 100L;
    private static final Clock NOON = Clock.fixed(Instant.parse("2026-07-01T12:00:00Z"), ZoneOffset.UTC);

    /** {@code localTime} in the zone the server schedules in. */
    private static Instant scheduled(String localTime) {
        return LocalDateTime.parse(localTime).atZone(ZoneId.systemDefault()).toInstant();
    }

    @Mock
    private ActiveConnections sources;

    @Mock
    private RecordedConnections recorded;

    @Mock
    private GitHubCalls gitHub;

    @Mock
    private ConnectedRepositoryRepository connected;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private RepositoryCounts counts;

    private final WorkspaceConnectionRef ref = new WorkspaceConnectionRef(
            IntegrationKind.GITHUB, WORKSPACE_ID, String.valueOf(INSTALLATION_ID), CONNECTION_ID);

    private static ConnectedRepository monitor(String name, long nativeId) {
        var monitor = new ConnectedRepository();
        monitor.setWorkspaceId(WORKSPACE_ID);
        monitor.setConnectionId(CONNECTION_ID);
        monitor.setNameWithOwner(name);
        monitor.setNativeId(nativeId);
        return monitor;
    }

    private GitHubConnectionSyncStateProvider provider(SyncSchedulerProperties properties, Clock clock) {
        return new GitHubConnectionSyncStateProvider(
                sources, recorded, gitHub, properties, connected, repositoryRepository, counts, clock);
    }

    private GitHubConnectionSyncStateProvider provider(SyncSchedulerProperties properties) {
        return provider(properties, NOON);
    }

    private static SyncSchedulerProperties schedulerProperties(boolean backfillEnabled) {
        return new SyncSchedulerProperties(
                7,
                "0 0 3 * * *",
                15,
                new BackfillProperties(backfillEnabled, 50, 100, 60),
                new FilterProperties(Set.of()));
    }

    private ActiveConnection githubAppConnection() {
        return gitHubApp(CONNECTION_ID, INSTALLATION_ID);
    }

    private ActiveConnection githubPatConnection() {
        return gitHubToken(CONNECTION_ID, "https://github.com");
    }

    private void active(ActiveConnection connection) {
        when(sources.findActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(connection));
        when(recorded.find(WORKSPACE_ID, connection.connectionId()))
                .thenReturn(Optional.of(recorded(connection, ConnectionState.ACTIVE)));
    }

    @Nested
    class Describe {

        @Test
        void appInstallationNotSuspended_webhookRegisteredTrueAndHealthy() {
            active(githubAppConnection());

            ConnectionSyncDetails details = provider(schedulerProperties(false)).describe(ref, CONNECTION_ID);

            assertThat(details.webhookRegistered()).isTrue();
            assertThat(details.vendorHealthDegraded()).isFalse();
        }

        @Test
        void appInstallationSuspended_vendorHealthDegraded() {
            active(gitHubApp(CONNECTION_ID, INSTALLATION_ID, ConnectionProblemType.PROVIDER_SUSPENDED));

            ConnectionSyncDetails details = provider(schedulerProperties(false)).describe(ref, CONNECTION_ID);

            assertThat(details.vendorHealthDegraded()).isTrue();
        }

        @Test
        void theSuspensionOfTheActiveInstallation_saysNothingAboutAnEndedOne() {
            when(sources.findActive(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(Optional.of(
                            gitHubApp(CONNECTION_ID + 1, INSTALLATION_ID, ConnectionProblemType.PROVIDER_SUSPENDED)));

            ConnectionSyncDetails details = provider(schedulerProperties(false)).describe(ref, CONNECTION_ID);

            assertThat(details.vendorHealthDegraded()).isFalse();
        }

        @Test
        void patConnection_webhookRegisteredNull() {
            active(githubPatConnection());

            ConnectionSyncDetails details = provider(schedulerProperties(false)).describe(ref, CONNECTION_ID);

            assertThat(details.webhookRegistered()).isNull();
            assertThat(details.vendorHealthDegraded()).isFalse();
        }

        @Test
        void rateLimitSnapshot_passedThroughFromTheClient() {
            active(githubAppConnection());
            RateLimitSnapshot snapshot =
                    new RateLimitSnapshot(5000, 4200, Instant.now().plusSeconds(1800), Instant.now(), null);
            when(gitHub.limitOf(WORKSPACE_ID, CONNECTION_ID)).thenReturn(Optional.of(snapshot));

            ConnectionSyncDetails details = provider(schedulerProperties(false)).describe(ref, CONNECTION_ID);

            assertThat(details.rateLimit()).isEqualTo(snapshot);
        }

        @Test
        void rateLimitNeverObserved_isNull() {
            active(githubAppConnection());

            ConnectionSyncDetails details = provider(schedulerProperties(false)).describe(ref, CONNECTION_ID);

            assertThat(details.rateLimit()).isNull();
        }

        @Test
        void nextScheduledSyncAt_isTheCronsNextRunAfterTheClock() {
            active(githubAppConnection());
            Clock clock = Clock.fixed(scheduled("2026-10-24T03:34"), ZoneOffset.UTC);

            Instant next = provider(schedulerProperties(false), clock)
                    .describe(ref, CONNECTION_ID)
                    .nextScheduledSyncAt();

            assertThat(next).isEqualTo(scheduled("2026-10-25T03:00"));
        }

        @Test
        void syncInterval_isTheCadenceOfTheConfiguredCron() {
            active(githubAppConnection());

            ConnectionSyncDetails details = provider(schedulerProperties(false)).describe(ref, CONNECTION_ID);

            // Without the cadence a "last synced 4h ago" reading is unjudgeable — callers cannot tell
            // stale from on-schedule. The configured cron fires daily, so the cadence is 24h.
            assertThat(details.syncInterval()).isEqualTo(Duration.ofHours(24));
            assertThat(details.nextScheduledSyncAt()).isNotNull();
        }

        @Test
        void nextScheduledSyncAt_invalidCron_isNull() {
            active(githubAppConnection());
            SyncSchedulerProperties broken = new SyncSchedulerProperties(
                    7, "not a cron", 15, new BackfillProperties(false, 50, 100, 60), new FilterProperties(Set.of()));

            assertThat(provider(broken).describe(ref, CONNECTION_ID).nextScheduledSyncAt())
                    .isNull();
        }

        @Test
        void backfillDisabled_stateIsDisabled() {
            active(githubAppConnection());

            ConnectionSyncDetails details = provider(schedulerProperties(false)).describe(ref, CONNECTION_ID);

            assertThat(details.backfill()).isEqualTo(new BackfillSummary("DISABLED", null));
        }

        @Test
        void backfillEnabledNoMonitoredRepos_stateIsNotStarted() {
            active(githubAppConnection());
            when(connected.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of());

            ConnectionSyncDetails details = provider(schedulerProperties(true)).describe(ref, CONNECTION_ID);

            assertNotNull(details.backfill());
            assertThat(details.backfill().state()).isEqualTo("NOT_STARTED");
            assertThat(details.backfill().percent()).isNull();
        }

        @Test
        void backfillEnabledAllComplete_stateIsCompleteAndPercentIsFull() {
            active(githubAppConnection());
            ConnectedRepository repo = monitor("acme/repo-a", 100L);
            repo.setId(500L);
            repo.setIssueBackfillHighWaterMark(100);
            repo.setIssueBackfillCheckpoint(0);
            repo.setPullRequestBackfillHighWaterMark(0);
            repo.setPullRequestBackfillCheckpoint(0);
            when(connected.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repo));

            ConnectionSyncDetails details = provider(schedulerProperties(true)).describe(ref, CONNECTION_ID);

            assertNotNull(details.backfill());
            assertThat(details.backfill().state()).isEqualTo("COMPLETE");
            assertThat(details.backfill().percent()).isEqualTo(100);
        }

        @Test
        void backfillEnabledPartialProgress_stateIsInProgressWithCoarsePercent() {
            active(githubAppConnection());
            ConnectedRepository repo = monitor("acme/repo-a", 100L);
            repo.setId(500L);
            repo.setIssueBackfillHighWaterMark(100);
            repo.setIssueBackfillCheckpoint(25);
            repo.setPullRequestBackfillHighWaterMark(0);
            repo.setPullRequestBackfillCheckpoint(0);
            when(connected.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repo));

            ConnectionSyncDetails details = provider(schedulerProperties(true)).describe(ref, CONNECTION_ID);

            assertNotNull(details.backfill());
            assertThat(details.backfill().state()).isEqualTo("IN_PROGRESS");
            assertThat(details.backfill().percent()).isEqualTo(75);
        }
    }

    @Nested
    class Resources {

        @Test
        void noMonitoredRepositories_returnsEmptyList() {
            when(connected.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of());

            List<SyncResourceState> resources =
                    provider(schedulerProperties(false)).resources(ref, CONNECTION_ID);

            assertThat(resources).isEmpty();
        }

        @Test
        void mapsConnectedRepository_withItemCountFromGroupedQuery() {
            ConnectedRepository repo = monitor("acme/repo-a", 100L);
            repo.setId(500L);
            repo.setRecentSyncError("Issue sync: ABORTED_ERROR");
            repo.setRepositorySyncedAt(Instant.now());
            repo.setHistoricalBackfillSyncError("Historical issue backfill aborted");
            Instant issuesSyncedAt = Instant.now().minusSeconds(60);
            Instant prsSyncedAt = Instant.now().minusSeconds(30);
            repo.setIssuesSyncedAt(issuesSyncedAt);
            repo.setPullRequestsSyncedAt(prsSyncedAt);
            when(connected.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repo));

            Repository repository = new Repository();
            repository.setId(900L);
            repository.setNameWithOwner("acme/repo-a");
            when(repositoryRepository.findMonitoredOnConnection(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repository));

            // Headline itemCount is issues + pull requests: 30 + 12 = 42.
            when(counts.of(anyCollection())).thenReturn(Map.of(900L, new ScmResourceCounts(30, 12, 0, 0, 0, 0)));

            List<SyncResourceState> resources =
                    provider(schedulerProperties(false)).resources(ref, CONNECTION_ID);

            assertThat(resources).hasSize(1);
            SyncResourceState resource = resources.get(0);
            assertThat(resource.id()).isEqualTo("500");
            assertThat(resource.externalId()).isEqualTo("acme/repo-a");
            assertThat(resource.type()).isEqualTo(SyncResourceState.Type.REPOSITORY);
            assertThat(resource.state()).isEqualTo("SYNCED");
            assertThat(resource.lastSyncedAt()).isEqualTo(prsSyncedAt);
            assertThat(resource.itemCount()).isEqualTo(42L);
            assertThat(resource.upstreamCount()).isNull();
            assertThat(resource.lastError()).isEqualTo("Issue sync: ABORTED_ERROR; Historical issue backfill aborted");
        }

        @Test
        void repositoryPendingInitialSync_stateReflectsPending() {
            ConnectedRepository repo = monitor("acme/repo-b", 101L);
            repo.setId(501L);
            when(connected.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repo));
            when(repositoryRepository.findMonitoredOnConnection(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of());

            List<SyncResourceState> resources =
                    provider(schedulerProperties(false)).resources(ref, CONNECTION_ID);

            assertThat(resources).hasSize(1);
            assertThat(resources.get(0).state()).isEqualTo("PENDING");
            assertThat(resources.get(0).itemCount()).isNull();
            assertThat(resources.get(0).lastSyncedAt()).isNull();
        }

        @Test
        void perEntityClassBreakdown_carriesAllSixClassesAndRollsUpToItemCount() {
            ConnectedRepository repo = monitor("acme/repo-a", 100L);
            repo.setId(500L);
            repo.setIssuesSyncedAt(Instant.now().minusSeconds(60));
            repo.setPullRequestsSyncedAt(Instant.now().minusSeconds(30));
            when(connected.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repo));

            Repository repository = new Repository();
            repository.setId(900L);
            repository.setNameWithOwner("acme/repo-a");
            when(repositoryRepository.findMonitoredOnConnection(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repository));
            when(counts.of(anyCollection())).thenReturn(Map.of(900L, new ScmResourceCounts(30, 12, 13, 14, 15, 16)));

            List<SyncResourceState> resources =
                    provider(schedulerProperties(false)).resources(ref, CONNECTION_ID);

            SyncResourceState resource = resources.get(0);
            assertThat(resource.counts())
                    .extracting(SyncResourceCount::key, SyncResourceCount::count)
                    .containsExactly(
                            tuple("issues", 30L),
                            tuple("pullRequests", 12L),
                            tuple("issueComments", 13L),
                            tuple("reviews", 14L),
                            tuple("reviewComments", 15L),
                            tuple("commits", 16L));
            // The headline must stay the rollup of only the classes the sync calls "items" — the
            // comment/review/commit counts are much larger and would visibly inflate it if included.
            assertThat(resource.itemCount()).isEqualTo(42L);
        }

        @Test
        void issuesStalledWhilePullRequestsFresh_watermarksAreReportedPerClassNotCollapsed() {
            Instant issuesSyncedAt = Instant.now().minus(Duration.ofDays(4));
            Instant prsSyncedAt = Instant.now().minusSeconds(30);
            ConnectedRepository repo = monitor("acme/repo-a", 100L);
            repo.setId(500L);
            repo.setIssuesSyncedAt(issuesSyncedAt);
            repo.setPullRequestsSyncedAt(prsSyncedAt);
            when(connected.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repo));

            Repository repository = new Repository();
            repository.setId(900L);
            repository.setNameWithOwner("acme/repo-a");
            when(repositoryRepository.findMonitoredOnConnection(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repository));
            when(counts.of(anyCollection())).thenReturn(Map.of(900L, new ScmResourceCounts(30, 12, 0, 0, 0, 0)));

            List<SyncResourceState> resources =
                    provider(schedulerProperties(false)).resources(ref, CONNECTION_ID);

            List<SyncResourceCount> counts = resources.get(0).counts();
            SyncResourceCount issues = counts.stream()
                    .filter(c -> c.key().equals("issues"))
                    .findFirst()
                    .orElseThrow();
            SyncResourceCount pullRequests = counts.stream()
                    .filter(c -> c.key().equals("pullRequests"))
                    .findFirst()
                    .orElseThrow();

            // This is the point of the breakdown: issues stopped four days ago while PRs kept syncing.
            // The row-level lastSyncedAt collapses both to the newest (latestNonNull) and shows green —
            // only the per-class watermarks make the stall visible.
            assertThat(issues.lastSyncedAt()).isEqualTo(issuesSyncedAt);
            assertThat(issues.lastSyncedAt()).isNotEqualTo(prsSyncedAt);
            assertThat(pullRequests.lastSyncedAt()).isEqualTo(prsSyncedAt);
            assertThat(resources.get(0).lastSyncedAt()).isEqualTo(prsSyncedAt);
        }

        @Test
        void monitorWithoutLocalRepositoryRow_reportsNoBreakdownRatherThanZeroes() {
            ConnectedRepository repo = monitor("acme/repo-b", 101L);
            repo.setId(501L);
            when(connected.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repo));
            when(repositoryRepository.findMonitoredOnConnection(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of());

            List<SyncResourceState> resources =
                    provider(schedulerProperties(false)).resources(ref, CONNECTION_ID);

            // Never-synced must stay distinct from synced-zero: six zero rows would assert we looked and
            // found nothing, when in fact we never looked.
            assertThat(resources.get(0).itemCount()).isNull();
            assertThat(resources.get(0).counts()).isEmpty();
        }

        @Test
        void backfillInProgress_percentReflectsRemainingAgainstHighWaterMark() {
            ConnectedRepository repo = monitor("acme/repo-c", 102L);
            repo.setId(502L);
            repo.setIssuesSyncedAt(Instant.now());
            repo.setPullRequestsSyncedAt(Instant.now());
            repo.setIssueBackfillHighWaterMark(100);
            repo.setIssueBackfillCheckpoint(25);
            repo.setPullRequestBackfillHighWaterMark(0);
            repo.setPullRequestBackfillCheckpoint(0);
            when(connected.findByWorkspaceIdAndConnectionId(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of(repo));
            when(repositoryRepository.findMonitoredOnConnection(WORKSPACE_ID, CONNECTION_ID))
                    .thenReturn(List.of());

            List<SyncResourceState> resources =
                    provider(schedulerProperties(false)).resources(ref, CONNECTION_ID);

            assertThat(resources).hasSize(1);
            assertThat(resources.get(0).backfillPercent()).isEqualTo(75);
            assertThat(resources.get(0).backfillCompletedThrough()).isNull();
        }
    }
}
