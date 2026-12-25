package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** What a migration, a cap and a count of the whole instance do to its runs. */
@Isolated("a migration stops the claims of the whole instance, and a cap counts its leased runs")
class RunsOfTheInstanceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AgentRuns runs;

    @Autowired
    private AgentRunRepository rows;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ApplicationContext beans;

    private long workspace;
    private long other;

    @BeforeEach
    void setUp() {
        workspace = workspaces
                .save(TestEntities.activeWorkspace("runs-" + UUID.randomUUID()))
                .getId();
        other = workspaces
                .save(TestEntities.activeWorkspace("runs-other-" + UUID.randomUUID()))
                .getId();
    }

    @Test
    void shouldCountOnlyInFlightReviewWorkForTheServerDrain() {
        int left = runs.leasedReviews();
        var measuring = enqueue(workspace, AgentRunBand.BATCH, "review:drain");
        var queued = enqueue(other, AgentRunBand.BATCH, "review:waiting");
        var composition = Objects.requireNonNull(transactions.execute(status ->
                runs.enqueue(other, AgentRunKind.REVIEW_COMPOSE, AgentRunBand.BATCH, "review:composing", null)));
        enqueueTurn(workspace, "conversation:drain");
        var measureLease = claimSubject(workspace, "review:drain").orElseThrow();
        transactions.executeWithoutResult(status -> {
            assertThat(runs.claimSubject(other, "review:composing", Set.of(AgentRunKind.REVIEW_COMPOSE)))
                    .isPresent();
            assertThat(AgentRunsFixtures.withoutTurnCap(beans)
                            .claimSubject(workspace, "conversation:drain", Set.of(AgentRunKind.TURN)))
                    .isPresent();
        });
        assertThat(runs.leasedReviews() - left).isEqualTo(2);
        assertThat(state(queued.id())).isEqualTo("QUEUED");
        assertThat(state(composition.id())).isEqualTo("LEASED");
        transactions.executeWithoutResult(status -> {
            assertThat(runs.renew(measureLease.fence())).isPresent();
            assertThat(runs.end(measureLease.fence(), AgentRunStopReason.COMPLETED))
                    .isEqualTo(AgentRuns.EndOutcome.ENDED);
        });
        assertThat(state(measuring.id())).isEqualTo("ENDED");
        assertThat(runs.leasedReviews() - left).isEqualTo(1);
    }

    @Test
    void shouldListTheRunsThatTheClaimOffersNextInItsOrderWithoutLeasingThem() {
        AgentRunRef batch = enqueue(workspace, AgentRunBand.BATCH, "review:due-batch");
        AgentRunRef interactive = enqueue(workspace, AgentRunBand.INTERACTIVE, "review:due-interactive");
        enqueue(workspace, AgentRunBand.BATCH, "review:due-batch");

        assertThat(due(AgentRunKind.REVIEW, 0))
                .as("the interactive run first, and a subject's younger run not at all")
                .containsExactly(interactive, batch);
        assertThat(due(AgentRunKind.REVIEW_COMPOSE, 0)).isEmpty();
        assertThat(runs.due(Set.of(AgentRunKind.REVIEW), 0, 1)).hasSize(1);
        int first = runs.due(Set.of(AgentRunKind.REVIEW), 0, Integer.MAX_VALUE).stream()
                .map(AgentRuns.DueRun::run)
                .toList()
                .indexOf(interactive);
        assertThat(due(AgentRunKind.REVIEW, first + 1))
                .as("the next page starts after the first run")
                .containsExactly(batch);
        assertThat(state(batch.id())).isEqualTo("QUEUED");
    }

    @Test
    void shouldLeaseNoRunOfACappedKindBeyondItsCap() {
        String conversation = "conversation:" + UUID.randomUUID();
        AgentRunRef first = enqueueTurn(workspace, conversation + "-a");
        AgentRunRef second = enqueueTurn(other, conversation + "-b");
        int leased = countLeasedTurns();

        AgentRunLease taken = claimCapped(leased + 1).orElseThrow();
        assertThat(taken.runId()).isEqualTo(first.id());
        assertThat(countLeasedTurns()).isEqualTo(leased + 1);
        assertThat(claimCapped(leased + 1)).as("the cap is taken").isEmpty();
        assertThat(state(second.id())).isEqualTo("QUEUED");
        transactions.executeWithoutResult(status -> assertThat(runs.end(taken.fence(), AgentRunStopReason.COMPLETED))
                .isEqualTo(AgentRuns.EndOutcome.ENDED));
        assertThat(claimCapped(leased + 1)).map(AgentRunLease::runId).contains(second.id());
    }

    @Test
    void shouldOfferAndLeaseNoRunWhileAMigrationRunsAndLeaseItOnceTheMigrationEnds() throws Exception {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:barrier");

        try (var _ = RunningMigration.start(dataSource)) {
            assertThat(transactions.<Optional<AgentRunLease>>execute(
                            status -> runs.claim(Set.of(AgentRunKind.REVIEW), List.of())))
                    .isEmpty();
            assertThat(claimSubject(workspace, "review:barrier")).isEmpty();
            Optional<AgentRunLease> capped = transactions.execute(status -> runs.claimCapped(AgentRunKind.REVIEW, 100));
            assertThat(capped).isEmpty();
            // Each in its own read-only transaction, as the dispatch and the wait read it.
            assertThat(runs.due(Set.of(AgentRunKind.REVIEW), 0, 100))
                    .as("no sandbox starts for the run")
                    .isEmpty();
            assertThat(runs.dueOf(Set.of(AgentRunKind.REVIEW), List.of(workspace), List.of("review:barrier")))
                    .as("no waiting next wakes for the run")
                    .isEmpty();
            assertThat(state(run.id())).isEqualTo("QUEUED");
        }

        assertThat(claimSubject(workspace, "review:barrier"))
                .map(AgentRunLease::runId)
                .contains(run.id());
    }

    @Test
    void shouldLetARunLeasedBeforeAMigrationRenewAndEndWhileTheMigrationRuns() throws Exception {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:in-flight");
        AgentRunLease lease = claimSubject(workspace, "review:in-flight").orElseThrow();

        try (var _ = RunningMigration.start(dataSource)) {
            transactions.executeWithoutResult(status -> {
                assertThat(runs.renew(lease.fence())).isPresent();
                assertThat(runs.end(lease.fence(), AgentRunStopReason.COMPLETED))
                        .isEqualTo(AgentRuns.EndOutcome.ENDED);
            });
            assertThat(state(run.id())).isEqualTo("ENDED");
        }
    }

    @Test
    void shouldRefuseANewLeaseOfAnyStatementShapeWhileAMigrationRunsAndLetTheMigrationTakeIt() throws Exception {
        AgentRunRef run = enqueue(workspace, AgentRunBand.BATCH, "review:shape");
        // Not the claim's own statement: a claim that forgot the barrier condition, written another way.
        String lease = "UPDATE agent_run r SET state = 'LEASED', lease_epoch = (r.lease_epoch + 1),"
                + " started_at = COALESCE(r.started_at, clock_timestamp()),"
                + " leased_until = clock_timestamp() + interval '1 minute' WHERE r.id = ?";

        try (var migration = RunningMigration.start(dataSource)) {
            assertThatThrownBy(() -> jdbc.update(lease, run.id())).hasMessageContaining("takes no new lease");
            assertThat(state(run.id())).isEqualTo("QUEUED");
            assertThat(migration.update(lease, run.id()))
                    .as("the migration's own session passes the barrier")
                    .isOne();
        }
        assertThat(state(run.id())).isEqualTo("LEASED");
    }

    /** The due runs of this test after the first {@code offset} of the instance, in the claim's order. */
    private List<AgentRunRef> due(AgentRunKind kind, int offset) {
        return runs.due(Set.of(kind), offset, Integer.MAX_VALUE).stream()
                .map(AgentRuns.DueRun::run)
                .filter(run -> run.workspaceId() == workspace || run.workspaceId() == other)
                .toList();
    }

    /**
     * A capped claim that passes over the queued turns that other tests left: a lease of one without the start of its
     * conversation turn cannot commit. The cap still counts every leased turn of the instance.
     */
    private Optional<AgentRunLease> claimCapped(int cap) {
        AgentRunRepository own = mock(AgentRunRepository.class, delegatesTo(rows));
        doAnswer(call -> rows.claim(
                        call.getArgument(0),
                        queuedRunsOfOthers(),
                        call.getArgument(2),
                        call.getArgument(3),
                        call.getArgument(4),
                        call.getArgument(5)))
                .when(own)
                .claim(any(), any(), anyLong(), anyLong(), anyLong(), any());
        var capped = new AgentRuns(
                own,
                runs.capacity(),
                new SimpleMeterRegistry(),
                beans.getBean(AuthorityGenerations.class),
                beans.getBean(Members.class),
                beans.getBean(AgentRunTiming.class),
                List.of());
        return Objects.requireNonNull(transactions.execute(status -> capped.claimCapped(AgentRunKind.TURN, cap)));
    }

    private List<UUID> queuedRunsOfOthers() {
        return jdbc
                .queryForList(
                        "SELECT id FROM agent_run WHERE state = 'QUEUED' AND COALESCE(workspace_id, 0) NOT IN (?, ?)",
                        UUID.class,
                        workspace,
                        other)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** The cap on turns counts the digests too. */
    private int countLeasedTurns() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_run WHERE kind IN ('TURN', 'DIGEST') AND state = 'LEASED'", Integer.class));
    }

    private Optional<AgentRunLease> claimSubject(long workspaceId, String subject) {
        return Objects.requireNonNull(
                transactions.execute(status -> runs.claimSubject(workspaceId, subject, Set.of(AgentRunKind.REVIEW))));
    }

    private AgentRunRef enqueue(long workspaceId, AgentRunBand band, String subject) {
        AgentRunRef run = Objects.requireNonNull(
                transactions.execute(status -> runs.enqueue(workspaceId, AgentRunKind.REVIEW, band, subject, null)));
        // Creation times of runs queued within one clock tick could tie; each run is a little later.
        sleep();
        return run;
    }

    private AgentRunRef enqueueTurn(long workspaceId, String subject) {
        AgentRunRef run = Objects.requireNonNull(transactions.execute(
                status -> runs.enqueue(workspaceId, AgentRunKind.TURN, AgentRunBand.INTERACTIVE, subject, null)));
        sleep();
        return run;
    }

    private static void sleep() {
        try {
            Thread.sleep(2); // NOPMD - the run's timestamps must differ, which needs real elapsed time
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private @Nullable String state(UUID runId) {
        return jdbc.query("SELECT state FROM agent_run WHERE id = ?", (rs, row) -> rs.getString(1), runId).stream()
                .findFirst()
                .orElse(null);
    }
}
