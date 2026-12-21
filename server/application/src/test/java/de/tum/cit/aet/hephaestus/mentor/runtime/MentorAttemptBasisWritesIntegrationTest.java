package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisEdgeRef;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.CommitmentItem;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalCommitments;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceRef;
import de.tum.cit.aet.hephaestus.mentor.spi.SourceScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * RUNTIME-INTERFACES-1.0 § 1.1 and § 1.3: a personal attempt records what it read before any bytes leave, and its packet
 * takes in only what this transaction recorded.
 */
class MentorAttemptBasisWritesIntegrationTest extends BaseIntegrationTest {
    private static final Instant READ_AT = Instant.parse("2026-11-30T08:00:00Z");

    @Autowired
    private MentorAttemptBasisWrites writes;

    @Autowired
    private MentorAttemptBasisRecorder recorder;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final long account = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    private UUID request;
    private UUID attempt;

    @BeforeEach
    void setUp() {
        long workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-basis-" + UUID.randomUUID()))
                .getId());
        request = request(account, workspace);
        attempt = leasedAttempt(account, request);
    }

    @Test
    void shouldRecordEachEdgeAfterTheLastOrdinalWithTheAttemptsOwner() {
        run(
                account,
                () -> writes.record(
                        account,
                        attempt,
                        List.of(
                                edge(BasisKind.ADVICE, "a1", READ_AT),
                                edge(BasisKind.MESSAGE, "m1", READ_AT.minusSeconds(60)))));
        run(
                account,
                () -> writes.record(account, attempt, List.of(edge(BasisKind.ADVICE, "a2", READ_AT.plusSeconds(60)))));

        var edges = owner.queryForList("""
                SELECT ordinal, account_id, owner_kind, team_id, workspace_id, kind, ref_id, ref_revision
                FROM mentor_attempt_basis_edge WHERE attempt_id = ? ORDER BY ordinal
                """, attempt);
        assertThat(edges).extracting(row -> row.get("ordinal")).containsExactly(0, 1, 2);
        assertThat(edges).extracting(row -> row.get("ref_id")).containsExactly("a1", "m1", "a2");
        assertThat(edges).allSatisfy(row -> {
            assertThat(row.get("account_id")).isEqualTo(account);
            assertThat(row.get("owner_kind")).isEqualTo("PERSONAL");
            assertThat(row.get("team_id")).isNull();
            assertThat(row.get("workspace_id")).isNull();
            assertThat(row.get("ref_revision")).isEqualTo("r1");
        });
        var basis = owner.queryForMap(
                "SELECT account_id, owner_kind FROM mentor_attempt_basis WHERE attempt_id = ?", attempt);
        assertThat(basis.get("account_id")).isEqualTo(account);
        assertThat(basis.get("owner_kind")).isEqualTo("PERSONAL");
    }

    @Test
    void shouldRememberAnEdgeOnlyInTheTransactionThatRecordedIt() {
        boolean inSame = inTransaction(() -> {
            writes.record(account, attempt, List.of(edge(BasisKind.ADVICE, "a1", READ_AT)));
            return MentorAttemptBasisWrites.recorded(attempt, BasisKind.ADVICE, "a1", "r1")
                    && !MentorAttemptBasisWrites.recorded(attempt, BasisKind.ADVICE, "a1", "r2")
                    && !MentorAttemptBasisWrites.recorded(attempt, BasisKind.MESSAGE, "a1", "r1");
        });
        boolean inNext = inTransaction(() -> MentorAttemptBasisWrites.recorded(attempt, BasisKind.ADVICE, "a1", "r1"));

        assertThat(inSame).isTrue();
        assertThat(inNext).isFalse();
    }

    @Test
    void shouldHideAnEdgeFromATransactionStartedInsideTheOneThatRecordedIt() {
        var inner = new TransactionTemplate(transactions);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        List<Boolean> seen = inTransaction(() -> {
            writes.record(account, attempt, List.of(edge(BasisKind.ADVICE, "a1", READ_AT)));
            boolean inInner = Objects.requireNonNull(
                    inner.execute(status -> MentorAttemptBasisWrites.recorded(attempt, BasisKind.ADVICE, "a1", "r1")));
            return List.of(inInner, MentorAttemptBasisWrites.recorded(attempt, BasisKind.ADVICE, "a1", "r1"));
        });

        assertThat(seen).containsExactly(false, true);
    }

    @Test
    void shouldKeepNothingOfARolledBackRecord() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofJob(account);
            writes.record(account, attempt, List.of(edge(BasisKind.ADVICE, "a1", READ_AT)));
            status.setRollbackOnly();
        });

        assertThat(inTransaction(() -> MentorAttemptBasisWrites.recorded(attempt, BasisKind.ADVICE, "a1", "r1")))
                .isFalse();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_attempt_basis_edge WHERE attempt_id = ?", Integer.class, attempt))
                .isZero();
    }

    /** Each case fences the attempt or names another owner's attempt: the write refuses and records nothing. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE mentor_attempt SET state = 'QUEUED', leased_until = NULL WHERE id = ?",
                "UPDATE mentor_attempt SET leased_until = now() - interval '1 second' WHERE id = ?",
                "UPDATE mentor_attempt SET state = 'ENDED', end_reason = 'FENCED', ended_at = now() WHERE id = ?",
                "UPDATE mentor_request SET version = 2 WHERE id = (SELECT request_id FROM mentor_attempt WHERE id = ?)",
                """
                UPDATE mentor_request SET state = 'STOPPED', end_reason = 'STOPPED', settled_at = now()
                WHERE id = (SELECT request_id FROM mentor_attempt WHERE id = ?)
                """
            })
    void shouldRefuseAnAttemptThatIsNotLiveAndRecordNothing(String fence) {
        owner.update(fence, attempt);

        assertThatThrownBy(() -> run(
                        account, () -> writes.record(account, attempt, List.of(edge(BasisKind.ADVICE, "a1", READ_AT)))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_attempt_basis_edge WHERE attempt_id = ?", Integer.class, attempt))
                .isZero();
    }

    /** The #6087 lapse rule: a lease that lapses while the write waits for the attempt's row is not live. */
    @Test
    void shouldRefuseAnAttemptWhoseLeaseLapsedWhileTheWriteWaitedForIt() throws Exception {
        owner.update(
                "UPDATE mentor_attempt SET leased_until = clock_timestamp() + interval '2 seconds' WHERE id = ?",
                attempt);
        var administrator = PostgreSQLTestContainer.administrator();
        try (var holder = DriverManager.getConnection(
                administrator.jdbcUrl(), administrator.username(), administrator.password())) {
            holder.setAutoCommit(false);
            var hold = new JdbcTemplate(new SingleConnectionDataSource(holder, true));
            hold.execute("SET LOCAL search_path TO " + owner.queryForObject("SELECT current_schema()", String.class));
            hold.queryForList("SELECT id FROM mentor_attempt WHERE id = ? FOR UPDATE", attempt);

            CompletableFuture<Void> write = CompletableFuture.runAsync(() -> run(
                    account, () -> writes.record(account, attempt, List.of(edge(BasisKind.ADVICE, "a1", READ_AT)))));
            // The first waiter for a row holds the row's tuple lock and waits for the holder's transaction.
            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> Boolean.TRUE.equals(owner.queryForObject("""
                    SELECT count(*) > 0 FROM pg_locks w
                    JOIN pg_locks t ON t.pid = w.pid AND t.locktype = 'tuple' AND t.relation = 'mentor_attempt'::regclass
                    WHERE NOT w.granted
                    """, Boolean.class)));
            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> Boolean.TRUE.equals(owner.queryForObject(
                            "SELECT leased_until <= clock_timestamp() FROM mentor_attempt WHERE id = ?",
                            Boolean.class,
                            attempt)));
            holder.commit();

            assertThatThrownBy(() -> write.get(30, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(IllegalStateException.class);
        }
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_attempt_basis_edge WHERE attempt_id = ?", Integer.class, attempt))
                .isZero();
    }

    @Test
    void shouldRefuseAnotherAccountsAttempt() {
        long other = account + 1;

        assertThatThrownBy(() ->
                        run(other, () -> writes.record(other, attempt, List.of(edge(BasisKind.ADVICE, "a1", READ_AT)))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_attempt_basis WHERE attempt_id = ?", Integer.class, attempt))
                .isZero();
    }

    @Test
    void shouldTakeIntoThePacketOnlyTheItemsWhoseEdgeThisTransactionRecorded() {
        CommitmentItem recorded = item("advice", "a1", false, "Keep commits small.");
        CommitmentItem unrecorded = item("advice", "a2", false, "Name each test by its behavior.");
        CommitmentItem noEdgeKind = item("preference", "p1", false, "Short answers.");
        PersonalCommitments reader = (accountId, attemptId) -> {
            writes.record(accountId, attemptId, List.of(edge(BasisKind.ADVICE, "a1", READ_AT)));
            return List.of(recorded, unrecorded, noEdgeKind);
        };
        var commitments = new PersonalTurnCommitments(
                new StaticListableBeanFactory(Map.of("reader", reader)).getBeanProvider(PersonalCommitments.class),
                recorder);

        List<ContextPacket.Item> items = inTransaction(() -> commitments.items(account, attempt));

        assertThat(items)
                .containsExactly(new ContextPacket.Item(
                        ContextPacket.Section.COMMITMENTS,
                        ContextPacket.Role.PERSON,
                        recorded.ref(),
                        false,
                        "Keep commits small."));
    }

    /** The sources under an answer come from these edges, so a claim that reads again keeps only what it read. */
    @Test
    void shouldNameOnlyWhatTheLatestReadRecordedWhenAClaimReadsAgain() {
        var read = new AtomicReference<>(List.of("first", "both"));
        PersonalCommitments reader = (accountId, attemptId) -> {
            writes.record(
                    accountId,
                    attemptId,
                    read.get().stream()
                            .map(id -> edge(BasisKind.ADVICE, id, READ_AT))
                            .toList());
            return List.of();
        };
        var commitments = new PersonalTurnCommitments(
                new StaticListableBeanFactory(Map.of("reader", reader)).getBeanProvider(PersonalCommitments.class),
                recorder);

        inTransaction(() -> commitments.items(account, attempt));
        assertThat(readBy(attempt)).containsExactly("first", "both");

        read.set(List.of("both", "second"));
        inTransaction(() -> commitments.items(account, attempt));
        assertThat(readBy(attempt)).containsExactly("both", "second");

        read.set(List.of());
        inTransaction(() -> commitments.items(account, attempt));
        assertThat(readBy(attempt)).isEmpty();
    }

    @Test
    void shouldLeaveTheSectionEmptyWithoutAReader() {
        var commitments = new PersonalTurnCommitments(
                new StaticListableBeanFactory().getBeanProvider(PersonalCommitments.class), recorder);

        assertThat(inTransaction(() -> commitments.items(account, attempt))).isEmpty();
    }

    /** What the attempt's basis names, in recorded order. */
    private List<@Nullable String> readBy(UUID attempt) {
        return owner.queryForList(
                "SELECT ref_id FROM mentor_attempt_basis_edge WHERE attempt_id = ? ORDER BY ordinal",
                String.class,
                attempt);
    }

    private CommitmentItem item(String kind, String id, boolean pinned, String text) {
        return new CommitmentItem(new SourceRef(kind, id, "r1", new SourceScope.Account(account)), text, pinned);
    }

    private static BasisEdgeRef edge(BasisKind kind, String id, Instant at) {
        return new BasisEdgeRef(kind, id, "r1", at.truncatedTo(ChronoUnit.MICROS));
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(account);
            return work.get();
        }));
    }

    private void run(long bound, Runnable work) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofJob(bound);
            work.run();
        });
    }

    private UUID request(long owned, long workspace) {
        UUID review = review(workspace);
        UUID id = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind)
                VALUES (?, ?, 'REVIEW', ?, ?, ?, 1, 'RUNNING', now(), now() + interval '2 hours', 'PERSONAL')
                """, id, owned, UUID.randomUUID(), review, workspace);
        return id;
    }

    private UUID leasedAttempt(long owned, UUID requestId) {
        UUID id = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, lease_token, leased_until, due_at, deadline, created_at, owner_kind)
                VALUES (?, ?, ?, 1, 'BACKGROUND', 'LEASED', 1, 1, ?, now() + interval '1 hour', now(),
                    now() + interval '2 hours', now(), 'PERSONAL')
                """, id, owned, requestId, UUID.randomUUID());
        return id;
    }

    private UUID review(long workspace) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,
                    audience)
                VALUES (?, ?, ?, 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, workspace, item);
        return review;
    }
}
