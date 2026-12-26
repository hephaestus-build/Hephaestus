package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class MeetingTransactionsIntegrationTest extends BaseIntegrationTest {
    private static final String A = "SELECT pg_advisory_xact_lock(7549, 1)";
    private static final String B = "SELECT pg_advisory_xact_lock(7549, 2)";

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private String locking(String... statements) {
        transactions.executeWithoutResult(status -> {
            for (String statement : statements) jdbc.execute(statement);
        });
        return "done";
    }

    @Test
    void shouldFailWhenTheTwoTakeTheSameLocksInOppositeOrders() {
        assertThatThrownBy(() -> meetings.meetInBothOrders(
                        () -> {}, Tx.stopping(() -> locking(A, B), A), Tx.stopping(() -> locking(B, A), B)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("stop each other");
    }

    @Test
    void shouldFailWhenTheCodeHidesTheDeadlockWithARetry() {
        assertThatThrownBy(() -> meetings.meet(
                        Tx.stopping(() -> retried(() -> locking(A, B)), A),
                        Tx.stopping(() -> retried(() -> locking(B, A)), B)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("stop each other");
    }

    @Test
    void shouldFailWhenTheDeadlockComesFromACheckAtTheCommit() {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        // Each holds its own key, and the trigger takes the key of the other at the commit. The table has a schema of
        // its own: other tests read the tables of the application's schema.
        owner.execute("CREATE SCHEMA meeting");
        try {
            owner.execute("GRANT USAGE ON SCHEMA meeting TO hephaestus_app");
            owner.execute("CREATE TABLE meeting.meeting_commit (id int)");
            owner.execute("GRANT INSERT ON meeting.meeting_commit TO hephaestus_app");
            owner.execute("""
                    CREATE FUNCTION meeting.meeting_commit() RETURNS trigger LANGUAGE plpgsql AS
                    'BEGIN PERFORM pg_advisory_xact_lock(7549, NEW.id); RETURN NULL; END'
                    """);
            owner.execute("""
                    CREATE CONSTRAINT TRIGGER meeting_commit AFTER INSERT ON meeting.meeting_commit
                    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION meeting.meeting_commit()
                    """);
            assertThatThrownBy(() -> meetings.meet(
                            Tx.stopping(
                                    () -> retried(() -> locking("INSERT INTO meeting.meeting_commit VALUES (2)", A)),
                                    A),
                            Tx.stopping(
                                    () -> retried(() -> locking("INSERT INTO meeting.meeting_commit VALUES (1)", B)),
                                    B)))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("stop each other")
                    .hasMessageEndingWith("at: commit");
        } finally {
            owner.execute("DROP SCHEMA meeting CASCADE");
        }
    }

    private static String retried(Runnable work) {
        try {
            work.run();
        } catch (PessimisticLockingFailureException deadlock) {
            work.run();
        }
        return "done";
    }

    @Test
    void shouldLetTheSecondWaitWhenBothTakeTheLocksInOneOrder() {
        var runs = new AtomicInteger();
        meetings.meetInBothOrders(
                runs::incrementAndGet, Tx.stopping(() -> locking(A, B), A), Tx.stopping(() -> locking(A, B), A));
        assertThat(runs).hasValue(2);

        assertThat(meetings.meet(Tx.stopping(() -> locking(A, B), A), Tx.running(() -> locking(A))))
                .isEqualTo(new MeetingTransactions.Outcome<>(true, "done", "done"));
    }

    @Test
    void shouldLetTheSecondEndWhileTheFirstHasReadAndNotLocked() {
        assertThat(meetings.meet(Tx.stopping(() -> locking("SELECT 7549", A), "7549"), Tx.running(() -> locking(A))))
                .isEqualTo(new MeetingTransactions.Outcome<>(false, "done", "done"));
    }

    @Test
    void shouldFailWhenATransactionNeverRunsTheStatementAfterWhichItStops() {
        var ended = new AtomicInteger();
        assertThatThrownBy(() -> meetings.meet(
                        Tx.stopping(
                                () -> {
                                    locking(A);
                                    return ended.incrementAndGet();
                                },
                                A),
                        Tx.stopping(() -> locking(B), A)))
                .isInstanceOf(AssertionError.class);
        assertThat(ended).as("the first ended before the failure came back").hasValue(1);
        assertThatThrownBy(() -> meetings.meet(Tx.stopping(() -> locking(A), B), Tx.running(() -> locking(A))))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("ran no statement with");
        assertThatThrownBy(() -> meetings.meet(Tx.stopping(() -> locking(A), A), Tx.stopping(() -> locking(B), A)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("The second transaction");
    }

    @Test
    void shouldReportTheFailureOfATransactionThatIsNoDeadlock() {
        assertThatThrownBy(() ->
                        meetings.meet(Tx.stopping(() -> locking(A, "SELECT 1/0"), A), Tx.running(() -> locking(B))))
                .hasRootCauseMessage("ERROR: division by zero");
    }
}
