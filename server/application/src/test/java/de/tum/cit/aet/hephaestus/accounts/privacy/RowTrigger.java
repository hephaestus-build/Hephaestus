package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A trigger on the rows of one test, for example to fail a store without a mock. The schema owner installs it, because
 * the application role cannot, and {@link #close()} drops it.
 *
 * <p>Other tests write the table meanwhile. A trigger waits for each of their open transactions, and every later writer
 * waits behind it. So each attempt waits only a moment, and then lets the others go first.
 */
public final class RowTrigger implements AutoCloseable {
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private final String name = "test_trigger_" + UUID.randomUUID().toString().replace("-", "");
    private final String table;

    private RowTrigger(String table, String kind, String event, String condition, String statements) {
        this.table = table;
        execute("CREATE FUNCTION public." + name
                + "() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER AS $$ " + statements + " $$; CREATE " + kind
                + " "
                + name + " " + event + " FOR EACH ROW WHEN (" + condition + ") EXECUTE FUNCTION public." + name + "()");
    }

    /**
     * Refuses each {@code event}, such as {@code UPDATE}, on a row of the table that meets the condition, such as
     * {@code OLD.id = 7}.
     */
    public static RowTrigger refusing(String table, String event, String condition) {
        return before(table, event, condition, "BEGIN RAISE EXCEPTION 'refused by a test'; END");
    }

    /**
     * Refuses the practices of a workspace of this account, for a workspace whose copy of the catalog fails after it
     * wrote the groups.
     */
    public static RowTrigger refusingPracticesOf(String accountLogin) {
        return before("practice", "INSERT", "true", """
                BEGIN
                    IF EXISTS (SELECT 1 FROM public.workspace w WHERE w.id = NEW.workspace_id AND w.account_login = '%s')
                    THEN RAISE EXCEPTION 'refused by a test';
                    END IF;
                    RETURN NEW;
                END
                """.formatted(accountLogin));
    }

    /** Runs the PL/pgSQL block before the event. */
    public static RowTrigger before(String table, String event, String condition, String block) {
        return new RowTrigger(table, "TRIGGER", "BEFORE " + event + " ON public." + table, condition, block);
    }

    /** Runs the PL/pgSQL block after the event. */
    public static RowTrigger after(String table, String event, String condition, String block) {
        return new RowTrigger(table, "TRIGGER", "AFTER " + event + " ON public." + table, condition, block);
    }

    /** Runs the PL/pgSQL block as the transaction of the event commits. */
    public static RowTrigger atCommit(String table, String event, String condition, String block) {
        return new RowTrigger(
                table,
                "CONSTRAINT TRIGGER",
                "AFTER " + event + " ON public." + table + " DEFERRABLE INITIALLY DEFERRED",
                condition,
                block);
    }

    @Override
    public void close() {
        execute("DROP TRIGGER " + name + " ON public." + table + "; DROP FUNCTION public." + name + "()");
    }

    /** All statements or none: PostgreSQL runs them in one transaction, on a connection of their own. */
    private void execute(String statements) {
        await().atMost(Duration.ofSeconds(30))
                .ignoreExceptionsMatching(RowTrigger::yielded)
                .until(() -> {
                    owner.execute("SET lock_timeout = '50ms'; " + statements);
                    return true;
                });
    }

    /** Whether the attempt met a lock, or a deadlock that PostgreSQL ended with it. */
    private static boolean yielded(Throwable failure) {
        return failure.getCause() instanceof SQLException sql
                && Set.of("55P03", "40P01").contains(Objects.requireNonNullElse(sql.getSQLState(), ""));
    }
}
