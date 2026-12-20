package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ProductFeedbackBrowserColumnDropMigrationTest {
    private static final String CHANGELOG = "-drop-product-feedback-user-agent.xml";

    @Test
    void shouldDropStoredBrowserStringsAndKeepTheRestOfEachReport() throws Exception {
        String databaseName =
                "feedback_browser_drop_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(databaseName);
        PostgreSQLTestContainer.applyDatabaseRoles(databaseName);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO account(id, display_name) VALUES (998521, 'Migration reporter');
                INSERT INTO product_feedback
                    (id, account_id, kind, message, page_path, app_version, user_agent, created_at, submission_minute)
                VALUES ('00000000-0000-0000-0000-000000998521', 998521, 'BUG', 'Synthetic report',
                    '/settings', 'test-release', 'Synthetic legacy browser', now(), date_trunc('minute', now()));
                """);
        String report = " FROM product_feedback p WHERE id = '00000000-0000-0000-0000-000000998521'";
        assertThat(PracticeMigrationFixture.column(owner, "SELECT user_agent" + report))
                .containsExactly("Synthetic legacy browser");
        var remaining = PracticeMigrationFixture.column(owner, "SELECT (to_jsonb(p) - 'user_agent')::text" + report);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT column_name::text FROM information_schema.columns"
                                + " WHERE table_schema = 'public' AND table_name = 'product_feedback'"
                                + " AND column_name = 'user_agent'"))
                .isEmpty();
        assertThat(PracticeMigrationFixture.column(owner, "SELECT to_jsonb(p)::text" + report))
                .containsExactlyElementsOf(remaining);
    }
}
