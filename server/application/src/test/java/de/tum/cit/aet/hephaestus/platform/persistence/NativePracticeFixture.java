package de.tum.cit.aet.hephaestus.platform.persistence;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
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
        seed(database, "feedback-parent.sql");
        return database;
    }

    /** Seeds the rows for a migration before reviews stored the kind of work. */
    static void seedResultParent(TestDatabase database) {
        seed(database, "review-before-item-origins.sql");
    }

    /** Seeds the feedback parent rows into an existing database. */
    static void seedFeedbackParent(TestDatabase database) {
        seed(database, "result-parent.sql");
        seed(database, "feedback-parent.sql");
    }

    /** The receipt migration runs before feedback keeps its item's kind and tool. */
    static void seedBeforeItemOrigins(TestDatabase database) {
        seedResultParent(database);
        seed(database, "feedback-before-item-origins.sql");
    }

    private static void seed(TestDatabase database, String file) {
        new ResourceDatabasePopulator(new ClassPathResource("db/practice-native/" + file))
                .execute(new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    static String insertResult(String outcome, String coverage) {
        return insertResult(outcome, coverage, "now()");
    }

    /** The same result, recorded at the SQL expression {@code recordedAt}. */
    static String insertResult(String outcome, String coverage, String recordedAt) {
        return "INSERT INTO"
                + " result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_version,person_account_id,outcome,summary,coverage,recorded_at)"
                + " SELECT"
                + " '00000000-0000-0000-0000-000000978021',workspace_id,id,978004,978005,item_id,item_kind,item_version,978003,'"
                + outcome + "','Review summary'," + coverage
                + "," + recordedAt + " FROM review WHERE id='00000000-0000-0000-0000-000000978011'";
    }
}
