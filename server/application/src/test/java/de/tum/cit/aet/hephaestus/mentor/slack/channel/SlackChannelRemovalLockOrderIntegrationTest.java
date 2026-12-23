package de.tum.cit.aet.hephaestus.mentor.slack.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An admin's removal of a Slack channel against a purge of the workspace and against Slack's own events of the channel.
 * A third transaction holds a queued action, so the first of the two stops with half of its locks while the second
 * starts. If they took the rows in opposite orders, PostgreSQL would end one of them as a deadlock.
 */
@TestPropertySource(
        properties = {
            "hephaestus.integration.slack.enabled=true",
            "hephaestus.integration.slack.signing-secret=test-signing-secret",
        })
class SlackChannelRemovalLockOrderIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String CHANNEL = "C1";
    private static final String OTHER_CHANNEL = "C2";

    @Autowired
    private SlackChannelConsentService consent;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private SlackChannelJoinActions joins;

    @Autowired
    private ProviderEventStore events;

    @Autowired
    private ProviderEventDispatch inbox;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private long workspaceId;

    @BeforeEach
    void setUp() {
        workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                "slack-removal-" + UUID.randomUUID().toString().substring(0, 8)));
        workspaceId = Objects.requireNonNull(workspace.getId());
    }

    /** The purge has deleted the stored events and has not reached the channels when the admin removes the channel. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldFinishAPurgeAndLetTheRemovalOfAChannelWaitForIt(CapturedOutput output) throws Exception {
        activeChannel(CHANNEL);
        queueAnAction(activeChannel(OTHER_CHANNEL));
        StoredEventHandling.stored(events, jdbc, workspaceId, "slack.T1." + CHANNEL + ".message");

        try (var threads = Executors.newVirtualThreadPerTaskExecutor();
                var held = new HeldActions()) {
            var holding = threads.submit(held);
            int holder = held.pid();
            var purge = threads.submit(
                    () -> lifecycle.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, null, null)));
            int purging = awaitWaiter(holder);
            var removal = threads.submit(() -> consent.transition(workspaceId, CHANNEL, ConsentState.REVOKED, null));
            awaitWaiter(purging);
            held.release();
            holding.get(30, TimeUnit.SECONDS);

            purge.get(30, TimeUnit.SECONDS);
            assertThatThrownBy(() -> removal.get(30, TimeUnit.SECONDS))
                    .as("the purge came first, so the removal finds no channel")
                    .hasCauseInstanceOf(EntityNotFoundException.class);
        }

        assertThat(workspaces.findById(workspaceId))
                .get()
                .extracting(Workspace::getStatus)
                .isEqualTo(Workspace.WorkspaceStatus.PURGED);
        assertNoPurgeRepeated(output);
        assertThat(channels.countByWorkspaceId(workspaceId)).isZero();
        assertThat(storedEvents()).isZero();
    }

    /** The admin's removal holds the channel and has not deleted its events when the purge starts. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldFinishTheRemovalOfAChannelAndLetAPurgeWaitForIt(CapturedOutput output) throws Exception {
        queueAnAction(activeChannel(CHANNEL));
        StoredEventHandling.stored(events, jdbc, workspaceId, "slack.T1." + CHANNEL + ".message");

        try (var threads = Executors.newVirtualThreadPerTaskExecutor();
                var held = new HeldActions()) {
            var holding = threads.submit(held);
            int holder = held.pid();
            var removal = threads.submit(() -> consent.transition(workspaceId, CHANNEL, ConsentState.REVOKED, null));
            int removing = awaitWaiter(holder);
            var purge = threads.submit(
                    () -> lifecycle.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, null, null)));
            awaitWaiter(holder, removing);
            held.release();
            holding.get(30, TimeUnit.SECONDS);

            assertThat(removal.get(30, TimeUnit.SECONDS).consentState()).isEqualTo(ConsentState.REVOKED);
            assertThat(purge.get(30, TimeUnit.SECONDS).getStatus()).isEqualTo(Workspace.WorkspaceStatus.PURGED);
        }

        assertNoPurgeRepeated(output);
        assertThat(channels.countByWorkspaceId(workspaceId)).isZero();
        assertThat(storedEvents()).isZero();
    }

    /** A purge that PostgreSQL rolled back to end a deadlock runs again and hides the deadlock. */
    private static void assertNoPurgeRepeated(CapturedOutput output) {
        assertThat(output.getAll()).doesNotContain("Workspace purge repeats");
    }

    enum SlackReport {
        DELETED("channel_deleted") {
            @Override
            void handle(SlackChannelConsentService consent, long workspaceId, EventAttempt attempt) {
                consent.revokeForPlatformEvent(
                        workspaceId, CHANNEL, Instant.now(), "channel deleted in Slack", attempt);
            }
        },
        ARCHIVED("channel_archive") {
            @Override
            void handle(SlackChannelConsentService consent, long workspaceId, EventAttempt attempt) {
                consent.pauseForPlatformEvent(workspaceId, CHANNEL, Instant.now(), "channel archived", attempt);
            }
        },
        RENAMED("channel_rename") {
            @Override
            void handle(SlackChannelConsentService consent, long workspaceId, EventAttempt attempt) {
                consent.renameChannel(workspaceId, CHANNEL, "new-name", attempt);
            }
        };

        private final String type;

        SlackReport(String type) {
            this.type = type;
        }

        abstract void handle(SlackChannelConsentService consent, long workspaceId, EventAttempt attempt);
    }

    /** The admin's removal holds the channel and has not deleted its events when Slack's own event of the channel comes. */
    @ParameterizedTest
    @EnumSource
    void shouldFinishARemovalAndLetTheChannelsOwnEventWaitForIt(SlackReport report) throws Exception {
        queueAnAction(activeChannel(CHANNEL));
        long event = StoredEventHandling.leased(events, jdbc, workspaceId, "slack.T1." + CHANNEL + "." + report.type);

        try (var threads = Executors.newVirtualThreadPerTaskExecutor();
                var held = new HeldActions()) {
            var holding = threads.submit(held);
            int holder = held.pid();
            var removal = threads.submit(() -> consent.transition(workspaceId, CHANNEL, ConsentState.REVOKED, null));
            int removing = awaitWaiter(holder);
            Future<?> reported = threads.submit(() -> StoredEventHandling.dispatch(
                    inbox, event, 1, Instant.now(), attempt -> report.handle(consent, workspaceId, attempt)));
            awaitWaiter(removing);
            held.release();
            holding.get(30, TimeUnit.SECONDS);

            assertThat(removal.get(30, TimeUnit.SECONDS).consentState()).isEqualTo(ConsentState.REVOKED);
            assertThatThrownBy(() -> reported.get(30, TimeUnit.SECONDS))
                    .as("the removal erased the event with the channel's other events")
                    .hasRootCauseMessage("erased-during-processing");
        }

        assertThat(storedEvents()).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM slack_channel_consent_event WHERE workspace_id = ? AND to_state = 'REVOKED'",
                        Long.class,
                        workspaceId))
                .isEqualTo(1);
    }

    private SlackMonitoredChannel activeChannel(String channelId) {
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setSlackTeamId("T1");
        channel.setSlackChannelId(channelId);
        channel.setConsentState(ConsentState.ACTIVE);
        return channels.saveAndFlush(channel);
    }

    private void queueAnAction(SlackMonitoredChannel channel) {
        transactions.executeWithoutResult(status -> joins.enqueue(channel, 1L));
    }

    private Long storedEvents() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM provider_event WHERE workspace_id = ?", Long.class, workspaceId));
    }

    /** Waits until a transaction waits for a lock of {@code holder}, and returns its backend. */
    private int awaitWaiter(int holder) throws InterruptedException {
        return awaitWaiter(holder, holder);
    }

    /** Waits until a backend other than {@code other} waits for a lock of one of the two, and returns it. */
    private int awaitWaiter(int holder, int other) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            var waiters = jdbc.queryForList(
                    "SELECT pid FROM pg_stat_activity WHERE pid <> ? AND pg_blocking_pids(pid) && ARRAY[?, ?]",
                    Integer.class,
                    other,
                    holder,
                    other);
            if (!waiters.isEmpty()) return waiters.getFirst();
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("no transaction waited for backend " + holder);
    }

    /** Holds the queued actions of the workspace until it is closed. */
    private final class HeldActions implements Runnable, AutoCloseable {
        private final AtomicInteger backend = new AtomicInteger();
        private final CountDownLatch taken = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        @Override
        public void run() {
            transactions.executeWithoutResult(status -> {
                backend.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                assertThat(jdbc.queryForList(
                                "SELECT id FROM agent_action WHERE workspace_id = ? FOR UPDATE", workspaceId))
                        .hasSize(1);
                taken.countDown();
                try {
                    if (!released.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("never released");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            });
        }

        int pid() throws InterruptedException {
            assertThat(taken.await(30, TimeUnit.SECONDS)).isTrue();
            return backend.get();
        }

        void release() {
            released.countDown();
        }

        @Override
        public void close() {
            release();
        }
    }
}
