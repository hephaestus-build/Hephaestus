package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class ScriptRunsLeaveMigrationTest {
    private static final String CHANGELOG = "-refactor-practice-script-runs-leave.xml";
    private static final String CONTEXT = "prod";
    private static final String LEFT = """
            SELECT relname::text FROM pg_class WHERE relname = 'review_job_script_run'
            UNION ALL SELECT proname::text FROM pg_proc WHERE proname = 'review_job_script_run_calls'
            """;

    /** The function comes from database-reader.sql of an earlier release, which an operator may never have run. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldDropTheTableWithAndWithoutTheFunctionOfTheDiagnosisLogin(boolean readerInstalled) throws Exception {
        var database = TestDatabaseCleanup.createDatabase(
                "script_runs_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        if (readerInstalled) PracticeMigrationFixture.execute(database, """
                CREATE SCHEMA diagnosis;
                CREATE FUNCTION diagnosis.review_job_script_run_calls(since timestamptz DEFAULT now() - interval '1 day')
                    RETURNS TABLE (job_id uuid, calls jsonb)
                    LANGUAGE sql STABLE SECURITY DEFINER SET search_path = pg_catalog, pg_temp
                AS 'SELECT r.job_id, r.calls FROM public.review_job_script_run r WHERE r.finished_at >= since';
                """);
        assertThat(PracticeMigrationFixture.column(database, LEFT)).hasSize(readerInstalled ? 2 : 1);

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(database, LEFT)).isEmpty();
    }
}
