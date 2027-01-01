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
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ByteArrayResource;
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
        seedParent(database);
        return database;
    }

    static TestDatabase resultParentAfterUpgrade(String context) throws Exception {
        var database = PracticeMigrationFixture.migratedDatabase(context);
        seedParent(database);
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

    /** Seeds the feedback parent rows into an existing database. */
    static void seedFeedbackParent(TestDatabase database) {
        seedParent(database);
        seedFeedback(database);
    }

    static void seedParent(TestDatabase database) {
        try {
            var sql = PracticeMigrationFixture.withTheToolOfItems(
                    database,
                    new ClassPathResource("db/practice-native/result-parent.sql")
                            .getContentAsString(StandardCharsets.UTF_8));
            new ResourceDatabasePopulator(new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8)))
                    .execute(new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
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
            if (PracticeMigrationFixture.column(
                            database,
                            "SELECT count(*) FROM information_schema.columns WHERE table_name='result' AND column_name='about_role'")
                    .contains("1"))
                sql = sql.replace(
                                "item_version,person_account_id,outcome",
                                "revision,about_account_id,about_role,outcome")
                        .replace("978003,'MET'", "978003,'AUTHOR','MET'");
            jdbc.execute(sql);
            if (Boolean.TRUE.equals(
                    jdbc.queryForObject("SELECT to_regclass('public.conversation') IS NOT NULL", Boolean.class)))
                seed(database, "previous-conversation.sql");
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

    /** A problem that the result of {@link #insertResult} saw, with one quote if {@code quote} is not null. */
    static String insertProblem(String id, int position, String severity, String basis, @Nullable String quote) {
        var result = "'00000000-0000-0000-0000-000000978021'";
        var problem = "INSERT INTO problem(id,workspace_id,item_id,practice_id,about_account_id,about_role,key)"
                + " VALUES('" + id + "',978001,978006,978004,978003,'AUTHOR','" + id + "');"
                + "INSERT INTO finding(id,result_id,problem_id,workspace_id,position,severity,statement,explanation,basis)"
                + " VALUES(gen_random_uuid()," + result + ",'" + id + "',978001," + position + ",'" + severity
                + "','Missing purpose','Describe the purpose.','" + basis + "');";
        return quote == null
                ? problem
                : problem + "INSERT INTO evidence(id,workspace_id,result_id,problem_id,ordinal,use,source,quote,digest)"
                        + " VALUES(gen_random_uuid(),978001," + result + ",'" + id + "'," + position
                        + ",'CLAIM','scm.pull-request.core','" + quote + "',encode(sha256(convert_to('" + quote
                        + "','UTF8')),'hex'));";
    }

    /** The same result, recorded at the SQL expression {@code recordedAt}. */
    static String insertResult(String outcome, String facts, String recordedAt) {
        return "INSERT INTO"
                + " result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,about_account_id,about_role,outcome,summary,facts,recorded_at)"
                + " SELECT"
                + " '00000000-0000-0000-0000-000000978021',workspace_id,id,978004,978005,item_id,item_kind,item_version,978003,'AUTHOR','"
                + outcome + "','Review summary'," + facts
                + "," + recordedAt + " FROM review WHERE id='00000000-0000-0000-0000-000000978011'";
    }
}
