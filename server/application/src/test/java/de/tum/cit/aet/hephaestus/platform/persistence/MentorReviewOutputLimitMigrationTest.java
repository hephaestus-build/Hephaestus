package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * The OUTPUT_LIMIT rollback restores the previous outcome checks and keeps every outcome that an earlier migration
 * allows. While a request holds OUTPUT_LIMIT, it refuses and changes nothing.
 */
@Tag("database")
class MentorReviewOutputLimitMigrationTest {
    private static final String CHANGELOG = "-fix-mentor-review-output-limit.xml";
    private static final String CONTEXT = "prod";

    private static final String CHECKS = """
            SELECT conname || ' ' || pg_get_constraintdef(oid) || ' validated=' || convalidated FROM pg_constraint
            WHERE conrelid = 'public.mentor_request'::regclass AND conname LIKE 'ck\\_mentor\\_request\\_%\\_outcome'
            ORDER BY 1
            """;

    private static final String OUTCOMES =
            "SELECT work_outcome FROM mentor_request WHERE workspace_id = 979700 ORDER BY id";

    private static final String ROWS = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (979700, 'mentor-output-limit-rollback', 'Mentor output limit rollback', 'mentor-output-limit-rollback',
                'ORG', 'ACTIVE');
            INSERT INTO item(id, workspace_id, kind, source_id, created_at)
            VALUES (979700, 979700, 'test.item', 979700, now());
            INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,
                audience)
            VALUES ('00000000-0000-0000-0000-000000979701', 979700, 979700, 'ITEM', 'test:1', 'REQUEST', now(),
                    'ITEM_REVISION', 'PERSONAL'),
                ('00000000-0000-0000-0000-000000979702', 979700, 979700, 'ITEM', 'test:2', 'REQUEST', now(),
                    'ITEM_REVISION', 'PERSONAL');
            INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                opened_at, deadline, owner_kind, work_outcome)
            VALUES ('00000000-0000-0000-0000-000000979703', 1, 'REVIEW', gen_random_uuid(),
                    '00000000-0000-0000-0000-000000979701', 979700, 1, 'OPEN', now(), now(), 'PERSONAL',
                    'TOO_LARGE'),
                ('00000000-0000-0000-0000-000000979704', 1, 'REVIEW', gen_random_uuid(),
                    '00000000-0000-0000-0000-000000979702', 979700, 1, 'OPEN', now(), now(), 'PERSONAL',
                    'REVIEW_PARTIAL');
            """;

    @Test
    void shouldRestoreThePreviousChecksAndKeepEarlierOutcomesWritableOnRollback() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        List<@Nullable String> before = PracticeMigrationFixture.column(owner, CHECKS);

        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        List<@Nullable String> after = PracticeMigrationFixture.column(owner, CHECKS);
        assertThat(after).as("the checks see the change set").isNotEqualTo(before);
        PracticeMigrationFixture.execute(owner, ROWS);

        liquibase(owner, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG));

        assertThat(PracticeMigrationFixture.column(owner, CHECKS)).containsExactlyElementsOf(before);
        PracticeMigrationFixture.execute(
                owner,
                "UPDATE mentor_request SET work_outcome = CASE work_outcome WHEN 'TOO_LARGE' THEN"
                        + " 'REVIEW_PARTIAL' ELSE 'TOO_LARGE' END WHERE workspace_id = 979700");
        assertThat(PracticeMigrationFixture.column(owner, OUTCOMES))
                .as("the earlier outcomes stay writable")
                .containsExactly("REVIEW_PARTIAL", "TOO_LARGE");

        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(owner, CHECKS)).containsExactlyElementsOf(after);
    }

    @Test
    void shouldRefuseTheRollbackWhileARequestHoldsOutputLimit() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        List<@Nullable String> after = PracticeMigrationFixture.column(owner, CHECKS);
        PracticeMigrationFixture.execute(owner, ROWS);
        PracticeMigrationFixture.execute(
                owner,
                "UPDATE mentor_request SET work_outcome = 'OUTPUT_LIMIT'"
                        + " WHERE id = '00000000-0000-0000-0000-000000979704'");

        assertThatThrownBy(() -> liquibase(
                        owner, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG)))
                .hasStackTraceContaining("Restore a verified backup instead");

        assertThat(PracticeMigrationFixture.column(owner, CHECKS)).containsExactlyElementsOf(after);
        assertThat(PracticeMigrationFixture.column(owner, OUTCOMES)).containsExactly("TOO_LARGE", "OUTPUT_LIMIT");
    }

    private static TestDatabase database() {
        String name = "mentor_output_limit_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private interface LiquibaseStep {
        void run(Liquibase liquibase) throws Exception;
    }

    private static void liquibase(TestDatabase database, LiquibaseStep step) throws Exception {
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            step.run(liquibase);
        }
    }
}
