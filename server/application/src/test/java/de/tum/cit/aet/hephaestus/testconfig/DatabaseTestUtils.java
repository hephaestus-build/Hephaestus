package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.privacy.IdentityRestriction;
import de.tum.cit.aet.hephaestus.accounts.privacy.IdentityRestrictionRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class DatabaseTestUtils {

    /** Includes join tables. The parent query already reads all rows of a partitioned table. */
    public static List<String> workspaceTables(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                SELECT CASE c.table_schema WHEN 'public' THEN '' ELSE c.table_schema || '.' END || c.table_name
                  FROM information_schema.columns c
                  JOIN information_schema.tables t ON t.table_schema = c.table_schema AND t.table_name = c.table_name
                 WHERE c.table_schema::regnamespace::oid IN""" + OwnSchemas.OIDS + """
                 AND c.column_name = 'workspace_id'
                   AND t.table_type = 'BASE TABLE'
                   AND NOT EXISTS (SELECT 1 FROM pg_catalog.pg_inherits i
                                    WHERE i.inhrelid = to_regclass(format('%I.%I', c.table_schema, c.table_name)))
                 ORDER BY 1
                """, String.class).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** How long the cleanup keeps asking for its table locks before it fails. */
    private static final Duration LOCK_PATIENCE = Duration.ofSeconds(30);

    private static final Duration LOCK_RETRY_PAUSE = Duration.ofMillis(10);

    /** What {@code NOWAIT} raises for a held table. */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final IdentityRestrictionRepository restrictions;
    private final String jdbcUrl;

    private final OwnerScope owners;
    private final TransactionTemplate transactions;

    public DatabaseTestUtils(
            IdentityRestrictionRepository restrictions,
            Environment environment,
            OwnerScope owners,
            TransactionTemplate transactions) {
        this.owners = owners;
        this.transactions = transactions;
        this.restrictions = restrictions;
        jdbcUrl = environment.getRequiredProperty("spring.datasource.url");
    }

    /** Supply the test workspace independently of the row so the database checks its owner. */
    public <R> R saveInWorkspace(long workspaceId, JpaRepository<R, ?> repository, R row) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.keepWorkspaceJob(workspaceId);
            return repository.saveAndFlush(row);
        }));
    }

    /** The context migrated its database before this call. */
    void deployRolesAgain() {
        PostgreSQLTestContainer.deployRolesAgain(jdbcUrl);
    }

    public UUID erase(long serverId, String userKey, @Nullable String providerTeamId) {
        var restriction = new IdentityRestriction();
        restriction.setServerId(serverId);
        restriction.setProviderUserKey(userKey);
        restriction.setProviderTeamId(providerTeamId == null ? "" : providerTeamId);
        restriction.setKind(IdentityRestriction.Kind.ERASED);
        return restrictions.saveAndFlush(restriction).getId();
    }

    /**
     * Runs {@code creation} while the database refuses the entry that the catalog of Learning installs last, so the copy
     * into a new workspace fails after it wrote other entries.
     */
    public void withFailingCatalogCopy(Runnable creation) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("""
                CREATE FUNCTION public.refuse_copy() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF (SELECT count(*) FROM public.learning_entry WHERE workspace_id=NEW.workspace_id)>10 THEN
                    RAISE EXCEPTION 'refused copy' USING ERRCODE='check_violation';
                  END IF;
                  RETURN NEW;
                END $$;
                CREATE TRIGGER refused_copy BEFORE INSERT ON learning_entry
                  FOR EACH ROW EXECUTE FUNCTION public.refuse_copy()
                """);
        try {
            creation.run();
        } finally {
            owner.execute("DROP TRIGGER refused_copy ON learning_entry; DROP FUNCTION public.refuse_copy()");
        }
    }

    /**
     * Empties every application table and deletes the fixture system secrets. The writers of each cached test context can
     * hold a table at any moment, and lock their tables in their own order. The cleanup therefore never waits for
     * another transaction: it gets all of its locks at once or starts again, so it is not part of a deadlock with one.
     */
    public void cleanDatabase() {
        DatabaseCleanupEvent event = new DatabaseCleanupEvent();
        event.begin();
        try {
            long deadline = System.nanoTime() + LOCK_PATIENCE.toNanos();
            while (true) {
                try {
                    TestDatabaseEraser.of(jdbcUrl).erase();
                    return;
                } catch (SQLException failure) {
                    if (!LOCK_NOT_AVAILABLE.equals(failure.getSQLState())) {
                        throw new IllegalStateException("The test database could not be cleaned", failure);
                    }
                    if (System.nanoTime() - deadline > 0) {
                        throw new IllegalStateException("Another transaction kept a table locked", failure);
                    }
                    LockSupport.parkNanos(LOCK_RETRY_PAUSE.toNanos());
                }
            }
        } finally {
            event.commit();
        }
    }

    @Name("hephaestus.test.DatabaseCleanup")
    @Label("Integration database cleanup")
    @Category({"Hephaestus", "Tests"})
    static final class DatabaseCleanupEvent extends Event {}
}
