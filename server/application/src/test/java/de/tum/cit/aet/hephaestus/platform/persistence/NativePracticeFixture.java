package de.tum.cit.aet.hephaestus.platform.persistence;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

final class NativePracticeFixture {
    private static final Map<String, TestDatabase> SCHEMA_TEMPLATES = new HashMap<>();

    private NativePracticeFixture() {}

    static synchronized TestDatabase schema(String context) {
        var template = SCHEMA_TEMPLATES.get(context);
        if (template == null) {
            template = PostgreSQLTestContainer.createDatabase("native_schema_" + context);
            PostgreSQLTestContainer.applyDatabaseRoles("native_schema_" + context);
            PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(template), context);
            SCHEMA_TEMPLATES.put(context, template);
        }
        return template;
    }

    static TestDatabase database(String context) {
        return TestDatabaseCleanup.copyDatabase(
                "native_" + UUID.randomUUID().toString().replace("-", ""), schema(context));
    }

    static TestDatabase checkParent(String context) {
        var database = database(context);
        seedParent(database);
        return database;
    }

    static TestDatabase feedbackParent(String context) {
        var database = checkParent(context);
        seedFeedback(database);
        return database;
    }

    /** Seeds the feedback parent rows into an existing database. */
    static void seedFeedbackParent(TestDatabase database) {
        seedParent(database);
        seedFeedback(database);
    }

    static void seedParent(TestDatabase database) {
        seed(database, "result-parent.sql");
    }

    static void seedFeedback(TestDatabase database) {
        seed(database, "feedback-parent.sql");
        seed(database, "copies.sql");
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
                + "INSERT INTO finding(id,check_id,problem_id,workspace_id,position,severity,statement,explanation,basis)"
                + " VALUES(gen_random_uuid()," + result + ",'" + id + "',978001," + position + ",'" + severity
                + "','Missing purpose','Describe the purpose.','" + basis + "');";
        return quote == null
                ? problem
                : problem + "INSERT INTO evidence(id,workspace_id,check_id,problem_id,ordinal,use,source,quote,digest)"
                        + " VALUES(gen_random_uuid(),978001," + result + ",'" + id + "'," + position
                        + ",'CLAIM','scm.pull-request.core','" + quote + "',encode(sha256(convert_to('" + quote
                        + "','UTF8')),'hex'));";
    }

    /** The same result, recorded at the SQL expression {@code recordedAt}. */
    static String insertResult(String outcome, String facts, String recordedAt) {
        return "INSERT INTO"
                + " review_check(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,revision,about_account_id,about_role,outcome,summary,facts,recorded_at)"
                + " SELECT"
                + " '00000000-0000-0000-0000-000000978021',workspace_id,id,978004,978005,item_id,item_kind,item_version,978003,'AUTHOR','"
                + outcome + "','Review summary'," + facts
                + "," + recordedAt + " FROM review WHERE id='00000000-0000-0000-0000-000000978011'";
    }
}
