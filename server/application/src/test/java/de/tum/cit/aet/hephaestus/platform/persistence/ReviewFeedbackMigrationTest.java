package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The record of what a team was told moves to the record of every audience, unchanged and still fixed. */
@Tag("database")
class ReviewFeedbackMigrationTest {
    private static final String CHANGELOG = "-feat-review-feedback.xml";
    private static final String DELIVERED = "00000000-0000-0000-0000-000000978201";
    private static final String WITHHELD = "00000000-0000-0000-0000-000000978202";
    private static final String OBSERVED = "00000000-0000-0000-0000-000000978203";

    private static final String RECORDS = """
            SELECT concat_ws(' ', review_id, workspace_id, audience, coalesce(account_id::text, '-'), state,
                coalesce(reason, '-'), to_char(changed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD'))
            FROM review_feedback ORDER BY review_id
            """;

    @Test
    void shouldMoveEachTeamRecordUnchangedAndKeepItFixed() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "review_feedback_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO project_team(id, workspace_id, name, created_at)
                VALUES ('00000000-0000-0000-0000-000000978200', 978001, 'Cups', now());
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, status, ordered_at,
                                   version_kind, audience, audience_team_id, feedback_producer)
                SELECT r.id::uuid, 978001, 978006, 'ITEM', 'team-' || r.producer || r.id, 'REQUEST', 'QUEUED', now(),
                       'ITEM_REVISION', 'TEAM', '00000000-0000-0000-0000-000000978200', r.producer
                FROM (VALUES ('%1$s', 'TEAM'), ('%2$s', 'TEAM'), ('%3$s', 'OBSERVATIONS')) AS r(id, producer);
                INSERT INTO team_feedback(review_id, workspace_id, state, stop_reason, recorded_at)
                VALUES ('%1$s', 978001, 'DELIVERED', NULL, '2026-12-01T10:00:00Z'),
                       ('%2$s', 978001, 'WITHHELD', 'AUDIENCE_GONE', '2026-12-02T10:00:00Z'),
                       ('%3$s', 978001, 'WITHHELD', 'NOT_REQUESTED', '2026-12-03T10:00:00Z');
                """.formatted(DELIVERED, WITHHELD, OBSERVED));

        upgrade(database);

        assertThat(PracticeMigrationFixture.column(database, RECORDS))
                .containsExactly(
                        DELIVERED + " 978001 TEAM - FEEDBACK - 2026-12-01",
                        WITHHELD + " 978001 TEAM - SILENT AUDIENCE_GONE 2026-12-02",
                        OBSERVED + " 978001 TEAM - SILENT NOT_REQUESTED 2026-12-03");
        assertThat(PracticeMigrationFixture.column(database, """
                        SELECT relname FROM pg_class WHERE relname LIKE 'team\\_feedback%'
                        UNION ALL
                        SELECT proname FROM pg_proc WHERE proname IN ('admit_team_feedback', 'refuse_team_feedback_change')
                        """))
                .as("what is left of the old table")
                .isEmpty();

        for (String change : List.of(
                "UPDATE review_feedback SET state = 'FEEDBACK', reason = NULL WHERE review_id = '" + WITHHELD + "'",
                "UPDATE review_feedback SET changed_at = now() WHERE review_id = '" + DELIVERED + "'")) {
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, change))
                    .as(change)
                    .hasMessageContaining("never changes");
        }
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, "DELETE FROM review_feedback WHERE review_id = '" + DELIVERED + "'"))
                .hasMessageContaining("goes only with its review");
        PracticeMigrationFixture.execute(database, "DELETE FROM review WHERE id = '" + DELIVERED + "'");
        assertThat(PracticeMigrationFixture.column(database, RECORDS)).hasSize(2);
    }

    private static void upgrade(TestDatabase database) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }
}
