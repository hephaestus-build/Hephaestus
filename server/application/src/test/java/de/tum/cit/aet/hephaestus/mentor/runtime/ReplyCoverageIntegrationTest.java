package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage.Source;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.transaction.BeforeTransaction;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Transactional
class ReplyCoverageIntegrationTest extends BaseIntegrationTest {
    private static final String KEY = "slack:v1:" + "1".repeat(40);
    private static final String OTHER = "slack:v1:" + "2".repeat(40);
    private static final String TS = "1700000000.000010";
    private static final long ACCOUNT = 8649995L;

    @Autowired
    private ReplyCoverage coverage;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private long workspace;

    @BeforeTransaction
    void setUp() {
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("reply-coverage-" + UUID.randomUUID()))
                .getId());
    }

    @BeforeEach
    void bindOwner() {
        owners.ofJob(ACCOUNT);
    }

    @Test
    void shouldCoverEachSourceAndAllowASameKeyRetry() {
        var a = source("000001");
        var b = source("000002");
        assertThat(coverage.cover(workspace, KEY, List.of(b, a))).isEqualTo(new ReplyCoverage.Covered());
        coverage.markPosted(workspace, KEY, TS);
        assertThat(coverage.cover(workspace, KEY, List.of(a, b))).isEqualTo(new ReplyCoverage.Covered());
        assertThat(rows(a, b))
                .allSatisfy(row ->
                        assertThat(row).containsEntry("delivery_key", KEY).containsEntry("post_ts", TS))
                .hasSize(2);
    }

    @Test
    void shouldReturnAllConflictsWithoutKeepingAFreeSource() {
        var free = source("000001");
        var first = source("000002");
        var second = source("000003");
        coverage.cover(workspace, OTHER, List.of(first, second));
        String displayName = "Renamed before the coverage attempt";
        workspaces.findById(workspace).orElseThrow().setDisplayName(displayName);

        assertThat(coverage.cover(workspace, KEY, List.of(second, free, first)))
                .isEqualTo(
                        new ReplyCoverage.AlreadyAnswered(Map.of(first.sourceKey(), OTHER, second.sourceKey(), OTHER)));
        assertThat(rows(free, free)).isEmpty();
        assertThat(rows(first, second)).hasSize(2);
        workspaces.flush();
        assertThat(jdbc.queryForObject("SELECT display_name FROM workspace WHERE id = ?", String.class, workspace))
                .isEqualTo(displayName);
    }

    @Test
    void shouldCoverOnlyOneBatchWhenTwoBatchesShareASource() throws Exception {
        var firstOnly = source("000001");
        var shared = source("000002");
        var secondOnly = source("000003");
        var ready = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> coverConcurrently(ready, KEY, List.of(shared, firstOnly)));
            var second = executor.submit(() -> coverConcurrently(ready, OTHER, List.of(secondOnly, shared)));

            var firstResult = first.get(30, TimeUnit.SECONDS);
            var secondResult = second.get(30, TimeUnit.SECONDS);
            boolean firstWon = firstResult instanceof ReplyCoverage.Covered;
            String winningKey = firstWon ? KEY : OTHER;
            var won = firstWon ? firstOnly : secondOnly;
            var lost = firstWon ? secondOnly : firstOnly;

            assertThat(List.of(firstResult, secondResult))
                    .containsExactlyInAnyOrder(
                            new ReplyCoverage.Covered(),
                            new ReplyCoverage.AlreadyAnswered(Map.of(shared.sourceKey(), winningKey)));
            assertThat(rows(shared, won))
                    .hasSize(2)
                    .allSatisfy(row -> assertThat(row).containsEntry("delivery_key", winningKey));
            assertThat(rows(lost, lost)).isEmpty();
        }
    }

    private ReplyCoverage.Cover coverConcurrently(CyclicBarrier ready, String deliveryKey, List<Source> batch) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(ACCOUNT);
            try {
                ready.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            } catch (BrokenBarrierException | TimeoutException failed) {
                throw new IllegalStateException(failed);
            }
            return coverage.cover(workspace, deliveryKey, batch);
        }));
    }

    @Test
    void shouldRecordThePostOnlyOnRowsOfThatDeliveryKey() {
        var answered = source("000001");
        var other = source("000002");
        coverage.cover(workspace, KEY, List.of(answered));
        coverage.cover(workspace, OTHER, List.of(other));
        coverage.markPosted(workspace, KEY, TS);

        assertThat(rows(answered, other)).extracting(row -> row.get("post_ts")).containsExactly(TS, null);
    }

    @Test
    void shouldHoldTheRequestLockWhenRecordingThePost() {
        var source = source("000001");
        insertCoverage(source);

        coverage.markPosted(workspace, KEY, TS);

        assertThat(owner.queryForList("""
            SELECT id FROM mentor_request WHERE account_id = ? AND owner_kind = 'PERSONAL' AND id = ?
            FOR UPDATE SKIP LOCKED
            """, UUID.class, source.accountId(), source.requestId()))
                .isEmpty();
    }

    @Test
    void shouldLeaveCoverageInAnotherWorkspaceUntouched() {
        var source = source("000001");
        coverage.cover(workspace, KEY, List.of(source));
        coverage.markPosted(workspace + 1, KEY, TS);
        assertThat(coverage.uncover(workspace + 1, source.sourceKey(), KEY)).isFalse();
        assertThat(rows(source, source))
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("post_ts", null));
    }

    @Test
    void shouldShowCoverageOnlyToItsOwner() {
        var source = source("000001");
        insertCoverage(source);
        assertThat(rows(source, source)).hasSize(1);

        var otherOwner = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        otherOwner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        otherOwner.executeWithoutResult(status -> {
            owners.ofJob(ACCOUNT + 1);
            assertThat(rows(source, source)).isEmpty();
        });
    }

    @Test
    void shouldUncoverAnUnpostedSourceOfTheSameKey() {
        var source = source("000001");
        coverage.cover(workspace, KEY, List.of(source));
        assertThat(coverage.uncover(workspace, source.sourceKey(), KEY)).isTrue();
        assertThat(rows(source, source)).isEmpty();
    }

    @Test
    void shouldKeepAPostedSource() {
        var source = source("000001");
        coverage.recoverPosted(workspace, KEY, TS, source);
        assertThat(coverage.uncover(workspace, source.sourceKey(), KEY)).isFalse();
        assertThat(rows(source, source)).hasSize(1);
    }

    @Test
    void shouldKeepASourceOfAnotherKey() {
        var source = source("000001");
        coverage.cover(workspace, OTHER, List.of(source));
        assertThat(coverage.uncover(workspace, source.sourceKey(), KEY)).isFalse();
        assertThat(rows(source, source)).hasSize(1);
    }

    @Test
    void shouldRestoreThePostedRowForAnUncoveredSource() {
        var source = source("000001");
        assertThat(coverage.recoverPosted(workspace, KEY, TS, source)).isEqualTo(ReplyCoverage.Recovery.RESTORED);
        assertThat(rows(source, source))
                .singleElement()
                .satisfies(row ->
                        assertThat(row).containsEntry("delivery_key", KEY).containsEntry("post_ts", TS));
    }

    @Test
    void shouldSetThePostOnASourceAlreadyCoveredByTheKey() {
        var source = source("000001");
        coverage.cover(workspace, KEY, List.of(source));
        assertThat(coverage.recoverPosted(workspace, KEY, TS, source)).isEqualTo(ReplyCoverage.Recovery.ALREADY);
        assertThat(rows(source, source))
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("post_ts", TS));
    }

    @Test
    void shouldKeepTheOtherKeyOnARecoveryConflict() {
        var source = source("000001");
        coverage.cover(workspace, OTHER, List.of(source));
        assertThat(coverage.recoverPosted(workspace, KEY, TS, source)).isEqualTo(ReplyCoverage.Recovery.CONFLICT);
        assertThat(rows(source, source))
                .singleElement()
                .satisfies(row ->
                        assertThat(row).containsEntry("delivery_key", OTHER).containsEntry("post_ts", null));
    }

    @Test
    void shouldDeleteCoverageWithTheMentorRequest() {
        var source = source("000001");
        coverage.recoverPosted(workspace, KEY, TS, source);
        assertThat(jdbc.update(
                        "DELETE FROM mentor_request WHERE account_id = ? AND id = ?",
                        source.accountId(),
                        source.requestId()))
                .isOne();
        assertThat(rows(source, source)).isEmpty();
    }

    private List<Map<String, @Nullable Object>> rows(Source first, Source last) {
        return jdbc.queryForList("""
            SELECT delivery_key, post_ts FROM reply_coverage
            WHERE workspace_id = ? AND source_key IN (?, ?) ORDER BY source_key
            """, workspace, first.sourceKey(), last.sourceKey());
    }

    private void insertCoverage(Source source) {
        assertThat(owner.update("""
            INSERT INTO reply_coverage (workspace_id, source_key, account_id, request_id, delivery_key)
            VALUES (?, ?, ?, ?, ?)
            """, workspace, source.sourceKey(), source.accountId(), source.requestId(), KEY))
                .isOne();
    }

    private Source source(String micros) {
        var request = UUID.randomUUID();
        var source = UUID.randomUUID();
        String ts = "1700000000." + micros;
        owner.update("""
            INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                producer, revision, state)
            VALUES (?, ?, 7, ?, 'D1', ?, 'MENTOR', ?, 'LIVE')
            """, source, ACCOUNT, workspace, source.toString(), ts);
        owner.update("""
            INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                audience_connection_id, audience_container_id, scope_account_generation, scope_reader_epoch,
                scope_consent_epoch, scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref,
                delivery_generation)
            VALUES (?, ?, ?, 1, 'OPEN', 'SLACK', 7, 'D1', 1, 1, 1, 'PERSONAL', now(), now(), ?, 'event', 0)
            """, request, ACCOUNT, source, ts);
        return new Source("slack:T1:D1:" + ts, ACCOUNT, request);
    }
}
