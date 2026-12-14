package de.tum.cit.aet.hephaestus.core.database;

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
 * The review intake's {@code REVIEW_UNFINISHED} reason. The upgrade accepts it on a populated table and leaves the
 * check validated. The rollback turns a stored one into {@code EXPIRED}, which the earlier release reads, and restores
 * the earlier check.
 */
@Tag("database")
class MentorEventReviewUnfinishedMigrationTest {
    private static final String CHANGELOG = "-fix-mentor-intake-waits-for-close.xml";
    private static final String CONTEXT = "prod";
    private static final String EVENT = "00000000-0000-0000-0000-000000979604";
    private static final String REFUSED = "00000000-0000-0000-0000-000000979607";
    private static final String REASONS =
            "SELECT id || ' ' || disposition || ' ' || reason FROM mentor_event WHERE workspace_id = 979600 ORDER BY id";

    private static final String CHECK = """
            SELECT pg_get_constraintdef(oid) || ' validated=' || convalidated FROM pg_constraint
            WHERE conname = 'ck_mentor_event_reason'
            """;

    private static final String ROWS = """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (979600, 'mentor-event-unfinished', 'Mentor event unfinished', 'mentor-event-unfinished', 'ORG',
                'ACTIVE');
            INSERT INTO item(id, workspace_id, kind, source_id, created_at)
            VALUES (979600, 979600, 'test.item', 979600, now());
            INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, audience, version_kind)
            VALUES ('00000000-0000-0000-0000-000000979602', 979600, 979600, 'ITEM', 'test:1', 'REQUEST', now(),
                'PERSONAL', 'ITEM_REVISION'),
                ('00000000-0000-0000-0000-000000979605', 979600, 979600, 'ITEM', 'test:2', 'REQUEST', now(),
                'PERSONAL', 'ITEM_REVISION');
            INSERT INTO mentor_event(id, account_id, kind, disposition, reason, workspace_id, review_id, job_id,
                admission_digest, occurred_at, received_at)
            VALUES ('00000000-0000-0000-0000-000000979607', 1, 'REVIEW_SEALED', 'RECORDED', 'OWNER_REFUSED', 979600,
                '00000000-0000-0000-0000-000000979605', '00000000-0000-0000-0000-000000979606', 'd' || repeat('0', 63),
                now(), now());
            """;

    private static final String UNFINISHED = """
            INSERT INTO mentor_event(id, account_id, kind, disposition, reason, workspace_id, review_id, job_id,
                admission_digest, occurred_at, received_at)
            VALUES ('%s', 1, 'REVIEW_SEALED', 'RECORDED', 'REVIEW_UNFINISHED', 979600,
                '00000000-0000-0000-0000-000000979602', '00000000-0000-0000-0000-000000979603', '%s', now(), now())
            """.formatted(EVENT, "c".repeat(64));

    @Test
    void shouldAcceptTheReasonOnAPopulatedTableAndReadItAsExpiredAfterARollback() throws Exception {
        String name = "mentor_event_unfinished_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        PracticeMigrationFixture.execute(owner, ROWS);
        List<@Nullable String> before = PracticeMigrationFixture.column(owner, CHECK);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, UNFINISHED))
                .as("the earlier check refuses the reason")
                .hasMessageContaining("ck_mentor_event_reason");

        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        List<@Nullable String> after = PracticeMigrationFixture.column(owner, CHECK);
        assertThat(after)
                .singleElement()
                .asString()
                .contains("REVIEW_UNFINISHED")
                .endsWith("validated=true");
        assertThat(PracticeMigrationFixture.column(owner, REASONS))
                .as("the upgrade keeps an existing reason")
                .containsExactly(REFUSED + " RECORDED OWNER_REFUSED");
        PracticeMigrationFixture.execute(owner, UNFINISHED);

        liquibase(owner, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG));

        assertThat(PracticeMigrationFixture.column(owner, CHECK)).containsExactlyElementsOf(before);
        assertThat(PracticeMigrationFixture.column(owner, REASONS))
                .as("the rollback rewrites only the new reason")
                .containsExactly(EVENT + " RECORDED EXPIRED", REFUSED + " RECORDED OWNER_REFUSED");

        liquibase(owner, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG));
        assertThat(PracticeMigrationFixture.column(owner, CHECK)).containsExactlyElementsOf(after);
        assertThat(PracticeMigrationFixture.column(owner, REASONS))
                .containsExactly(EVENT + " RECORDED EXPIRED", REFUSED + " RECORDED OWNER_REFUSED");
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
