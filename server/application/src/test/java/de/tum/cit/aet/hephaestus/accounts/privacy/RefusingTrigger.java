package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A trigger that refuses one kind of statement on one row, so a store fails without a mock. The schema owner installs
 * it, because the application role cannot, and {@link #close()} drops it.
 */
final class RefusingTrigger implements AutoCloseable {
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private final String name = "test_refuse_" + UUID.randomUUID().toString().replace("-", "");
    private final String table;

    /**
     * Refuses each {@code event} ({@code UPDATE} or {@code DELETE}) on the row of {@code table} whose column is id.
     *
     * @param table with its schema, unless that is {@code public}
     */
    RefusingTrigger(String table, String event, String column, long id) {
        this.table = table.contains(".") ? table : "public." + table;
        owner.execute("CREATE FUNCTION public." + name
                + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'refused by a test'; END $$");
        owner.execute("CREATE TRIGGER " + name + " BEFORE " + event + " ON " + this.table + " FOR EACH ROW WHEN (OLD."
                + column + " = " + id + ") EXECUTE FUNCTION public." + name + "()");
    }

    @Override
    public void close() {
        owner.execute("DROP TRIGGER " + name + " ON " + table);
        owner.execute("DROP FUNCTION public." + name + "()");
    }
}
