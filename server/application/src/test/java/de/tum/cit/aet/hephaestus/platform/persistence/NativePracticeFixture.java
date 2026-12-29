package de.tum.cit.aet.hephaestus.platform.persistence;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

final class NativePracticeFixture {
    private static final Map<String, TestDatabase> SCHEMA_TEMPLATES = new HashMap<>();

    private NativePracticeFixture() {}

    static synchronized TestDatabase database(String context) {
        var template = SCHEMA_TEMPLATES.get(context);
        if (template == null) {
            template = PostgreSQLTestContainer.createDatabase("native_schema_" + context);
            PostgreSQLTestContainer.migrateDatabase(template, context);
            SCHEMA_TEMPLATES.put(context, template);
        }
        return TestDatabaseCleanup.copyDatabase(
                "native_" + UUID.randomUUID().toString().replace("-", ""), template);
    }

    static TestDatabase resultParent(String context) {
        var database = database(context);
        seed(database, "result-parent.sql");
        return database;
    }

    static TestDatabase resultParentAfterUpgrade(String context) throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase(context);
        seed(database, "result-parent.sql");
        return database;
    }

    static TestDatabase feedbackParent(String context) {
        var database = resultParent(context);
        seedFeedback(database);
        return database;
    }

    /** Seeds the rows for a migration before reviews stored the kind of work. */
    static void seedResultParent(TestDatabase database) {
        seed(database, "review-before-item-origins.sql");
    }

    /** The result parent on a schema that still requires a contract in reads. */
    static void seedBeforeSourceContractRemoval(TestDatabase database) throws IOException {
        var sql = new ClassPathResource("db/practice-native/result-parent.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        PracticeMigrationFixture.execute(database, sql.replace("\"reads\":{", "\"reads\":{\"contract\":\"3.0.0\","));
    }

    /** Seeds the feedback parent rows into an existing database. */
    static void seedFeedbackParent(TestDatabase database) {
        seed(database, "result-parent.sql");
        seedFeedback(database);
    }

    // A conversion test also uses this fixture on the schema before the sources moved.
    static void seedFeedback(TestDatabase database) {
        var jdbc = new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        var fixture = new ClassPathResource("db/practice-native/feedback-parent.sql");
        try {
            var sql = fixture.getContentAsString(StandardCharsets.UTF_8);
            if (Boolean.TRUE.equals(
                    jdbc.queryForObject("SELECT to_regclass('public.text_source') IS NOT NULL", Boolean.class)))
                sql = sql.replace("feedback_basis", "text_source");
            if (PracticeMigrationFixture.column(
                            database,
                            "SELECT count(*) FROM information_schema.columns WHERE table_name='result' AND column_name='facts'")
                    .contains("1")) sql = sql.replace("summary,coverage", "summary,facts");
            jdbc.execute(sql);
            seed(
                    database,
                    PracticeMigrationFixture.column(database, "SELECT to_regclass('comment_placement') IS NULL")
                                    .contains("t")
                            ? "previous-copies.sql"
                            : "copies.sql");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** The receipt migration runs before feedback keeps its item's kind and tool. */
    static void seedBeforeItemOrigins(TestDatabase database) {
        seedResultParent(database);
        seed(database, "feedback-before-item-origins.sql");
    }

    static void seed(TestDatabase database, String file) {
        new ResourceDatabasePopulator(new ClassPathResource("db/practice-native/" + file))
                .execute(new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    static String insertResult(String outcome, String facts) {
        return insertResult(outcome, facts, "now()");
    }

    /** The same result, recorded at the SQL expression {@code recordedAt}. */
    static String insertResult(String outcome, String facts, String recordedAt) {
        return "INSERT INTO"
                + " result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_version,person_account_id,outcome,summary,facts,recorded_at)"
                + " SELECT"
                + " '00000000-0000-0000-0000-000000978021',workspace_id,id,978004,978005,item_id,item_kind,item_version,978003,'"
                + outcome + "','Review summary'," + facts
                + "," + recordedAt + " FROM review WHERE id='00000000-0000-0000-0000-000000978011'";
    }
}
