package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;

/** The stored results, problems and quotes of the last release become rows of the new tables. */
@Tag("database")
class ResultRowsMigrationTest {
    private static final String CHANGELOG = "-feat-runtime.xml";
    private static final String WAITS = "id='00000000-0000-4000-8000-000000981761'";
    private static final String UNDECIDED = "id='00000000-0000-4000-8000-000000981720'";
    private static final String LINES = "id='00000000-0000-4000-8000-000000981731'";

    @ParameterizedTest
    @ValueSource(strings = {"1.0.0-baseline", CHANGELOG})
    void shouldConvertTheRowsOfTheLastReleaseOnceNoThreadWaitsForThem(String release) throws Exception {
        var name = "result_rows_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        if (release.equals(CHANGELOG)) PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        else
            try (var liquibase = open(database)) {
                liquibase.update(release, new Contexts("prod"), new LabelExpression());
            }
        execute(database, script("seed"));
        assertThat(column(database, "SELECT count(*)::text FROM problem_lineage WHERE workspace_id=981700"))
                .containsExactly("4");
        execute(database, """
                INSERT INTO event_publication(id,listener_id,event_type,serialized_event,publication_date)
                VALUES('00000000-0000-4000-8000-000000981761',
                    'x.FeedbackThreadResolver.recorded(x.ProblemLineageRecorded)','x','{}',now())
                """);

        // As in an upgrade: the login that owns the schema is no superuser.
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        try (var liquibase = open(PostgreSQLTestContainer.asOwner(database))) {
            assertThatThrownBy(() -> liquibase.update(new Contexts("prod")))
                    .hasStackTraceContaining("Feedback threads still wait for an answer");
            assertThat(column(database, "SELECT count(*)::text FROM problem_lineage WHERE workspace_id=981700"))
                    .as("the stop changed nothing")
                    .containsExactly("4");
            // Stands for the restored backup, whose earlier release finished the thread.
            execute(database, "UPDATE event_publication SET completion_date=now() WHERE " + WAITS);
            // The last release wrote neither row. Damaged data stops the upgrade and is not lost.
            damaged(database, "UPDATE result SET severity='MAJOR' WHERE " + UNDECIDED);
            assertThatThrownBy(() -> liquibase.update(new Contexts("prod")))
                    .hasStackTraceContaining(
                            "1 results have a severity that none of their problems has. Restore the backup");
            damaged(database, "UPDATE result SET severity=NULL WHERE " + UNDECIDED);
            damaged(
                    database,
                    "UPDATE problem SET citations=replace(citations::text,': 7',': 99999999999')::jsonb WHERE "
                            + LINES);
            assertThatThrownBy(() -> liquibase.update(new Contexts("prod")))
                    .hasStackTraceContaining("1 quotes differ from their old place or digest");
            damaged(
                    database,
                    "UPDATE problem SET citations=replace(citations::text,': 99999999999',': 7')::jsonb WHERE "
                            + LINES);
            liquibase.update(new Contexts("prod"));
        }

        execute(database, script("expect"));
        assertThat(column(database, "SELECT id::text FROM event_publication WHERE " + WAITS))
                .isEmpty();
        // Each of them ended as REPLACED, also the one whose newer result is gone. The one that is left ended as
        // WORK_CHANGED, which ResultFreshness reads from the work.
        assertThat(column(
                        database,
                        "SELECT right(r.id::text,2) FROM result r JOIN review v ON v.id=r.review_id"
                                + " WHERE r.workspace_id=981700 AND " + ResultRepository.REPLACED + " ORDER BY r.id"))
                .containsExactly("19", "20", "21", "22", "24");
    }

    /** Changes a row past the triggers that would refuse it. */
    private static void damaged(TestDatabase database, String update) {
        execute(database, "BEGIN; SET LOCAL session_replication_role=replica; " + update + "; COMMIT");
    }

    private static Liquibase open(TestDatabase database) throws Exception {
        var connection = PracticeMigrationFixture.dataSource(database).getConnection();
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static String script(String part) throws Exception {
        return new ClassPathResource("db/cutover-seeds/result-rows." + part + ".sql")
                .getContentAsString(StandardCharsets.UTF_8);
    }
}
