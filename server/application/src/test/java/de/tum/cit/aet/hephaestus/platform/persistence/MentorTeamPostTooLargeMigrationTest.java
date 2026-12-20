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
 * The TOO_LARGE rollback restores the previous outcome checks and keeps every outcome that an earlier migration allows.
 * While a request holds TOO_LARGE, it refuses and changes nothing.
 */
@Tag("database")
class MentorTeamPostTooLargeMigrationTest {
    private static final String CHANGELOG = "-feat-mentor-team-post-too-large.xml";
    private static final String CONTEXT = "prod";

    private static final String CHECKS = """
            SELECT conname || ' ' || pg_get_constraintdef(oid) || ' validated=' || convalidated FROM pg_constraint
            WHERE conrelid = 'public.mentor_request'::regclass AND conname LIKE 'ck\\_mentor\\_request\\_%\\_outcome'
            ORDER BY 1
            """;

    private static final String OUTCOMES =
            "SELECT work_outcome FROM mentor_request WHERE workspace_id = 979600 ORDER BY id";

    private static final String ROWS = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (979600, 'mentor-too-large-rollback', 'Mentor too large rollback', 'mentor-too-large-rollback',
                'ORG', 'ACTIVE');
            INSERT INTO item(id, workspace_id, kind, source_id, created_at)
            VALUES (979600, 979600, 'test.item', 979600, now());
            INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,
                audience)
            VALUES ('00000000-0000-0000-0000-000000979601', 979600, 979600, 'ITEM', 'test:1', 'REQUEST', now(),
                    'ITEM_REVISION', 'PERSONAL'),
                ('00000000-0000-0000-0000-000000979602', 979600, 979600, 'ITEM', 'test:2', 'REQUEST', now(),
                    'ITEM_REVISION', 'PERSONAL');
            INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                opened_at, deadline, owner_kind, work_outcome)
            VALUES ('00000000-0000-0000-0000-000000979603', 1, 'REVIEW', gen_random_uuid(),
                    '00000000-0000-0000-0000-000000979601', 979600, 1, 'OPEN', now(), now(), 'PERSONAL',
                    'NO_LINKED_AUTHOR'),
                ('00000000-0000-0000-0000-000000979604', 1, 'REVIEW', gen_random_uuid(),
                    '00000000-0000-0000-0000-000000979602', 979600, 1, 'OPEN', now(), now(), 'PERSONAL',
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
                "UPDATE mentor_request SET work_outcome = CASE work_outcome WHEN 'NO_LINKED_AUTHOR' THEN"
                        + " 'REVIEW_PARTIAL' ELSE 'NO_LINKED_AUTHOR' END WHERE workspace_id = 979600");
        assertThat(PracticeMigrationFixture.column(owner, OUTCOMES))
                .as("the earlier outcomes stay writable")
                .containsExactly("REVIEW_PARTIAL", "NO_LINKED_AUTHOR");

        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(owner, CHECKS)).containsExactlyElementsOf(after);
    }

    @Test
    void shouldRefuseTheRollbackWhileARequestHoldsTooLarge() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        List<@Nullable String> after = PracticeMigrationFixture.column(owner, CHECKS);
        PracticeMigrationFixture.execute(owner, ROWS);
        PracticeMigrationFixture.execute(
                owner,
                "UPDATE mentor_request SET work_outcome = 'TOO_LARGE'"
                        + " WHERE id = '00000000-0000-0000-0000-000000979604'");

        assertThatThrownBy(() -> liquibase(
                        owner, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG)))
                .hasStackTraceContaining("Restore a verified backup instead");

        assertThat(PracticeMigrationFixture.column(owner, CHECKS)).containsExactlyElementsOf(after);
        assertThat(PracticeMigrationFixture.column(owner, OUTCOMES)).containsExactly("NO_LINKED_AUTHOR", "TOO_LARGE");
    }

    private static TestDatabase database() {
        String name = "mentor_too_large_" + UUID.randomUUID().toString().replace("-", "");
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
