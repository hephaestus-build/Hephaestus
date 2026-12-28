package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class HomeFeedbackMigrationTest {
    private static final String CHANGELOG = "-feat-home-feedback.xml";

    @Test
    void shouldPreserveTheReleaseSeedBeforeAndAfterTheUpgrade() throws Exception {
        var old = PostgreSQLTestContainer.createDatabase(
                "home_seed_old_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(old, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(old, seed("seed"));
        try (var connection = DriverManager.getConnection(old.jdbcUrl(), old.username(), old.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        PracticeMigrationFixture.execute(old, seed("expect"));

        var current = PracticeMigrationFixture.migratedDatabase("prod");
        PracticeMigrationFixture.execute(current, seed("seed"));
        PracticeMigrationFixture.execute(current, seed("expect"));
    }

    private static String seed(String kind) throws Exception {
        try (var input = Objects.requireNonNull(HomeFeedbackMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/home-feedback." + kind + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void shouldKeepEveryResponseAndOnlyMarkPreviouslyOpenedFeedbackSeen() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "home_feedback_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = replica;
                INSERT INTO feedback(id, workspace_id, review_id, person_account_id, destination, state, delivered_at,
                                     audience, reviewed_item_id)
                VALUES ('00000000-0000-0000-0000-000000990001', 990001,
                        '00000000-0000-0000-0000-000000990010', 990003, 'PRACTICE_PAGE', 'DELIVERED',
                        '2026-10-19T13:00:00Z', 'OPEN', 990011),
                       ('00000000-0000-0000-0000-000000990002', 990001,
                        '00000000-0000-0000-0000-000000990010', 990003, 'PRACTICE_PAGE', 'READY', NULL,
                        'OPEN', 990011);
                INSERT INTO feedback_response (id, workspace_id, feedback_id, resolution, usefulness, comment, created_at)
                SELECT ('00000000-0000-0000-0000-00000099002' || n)::uuid, 990001,
                       '00000000-0000-0000-0000-000000990001', resolution, usefulness, comment,
                       timestamptz '2026-10-19T14:00:00Z' + n * interval '1 minute'
                  FROM (VALUES (1, NULL, 'HELPFUL', 'First rating'),
                               (2, NULL, 'UNHELPFUL', 'Changed rating'),
                               (3, 'ADDRESSED', 'UNHELPFUL', 'First answer'),
                               (4, 'DISAGREE', 'UNHELPFUL', 'Changed answer'),
                               (5, 'DISAGREE', 'HELPFUL', 'Changed answer')) AS acts(n, resolution, usefulness, comment);
                INSERT INTO feedback_decision (id, workspace_id, feedback_id, action, actor_account_id, note, decided_at)
                VALUES ('00000000-0000-0000-0000-000000990030', 990001,
                        '00000000-0000-0000-0000-000000990001', 'WITHDRAW', 990003,
                        'Withdrawn after the response', '2026-10-19T14:10:00Z');
                SET session_replication_role = DEFAULT;
                """);
        String oldWords = "SELECT comment FROM feedback_response WHERE workspace_id = 990001 ORDER BY id";
        var wording = PracticeMigrationFixture.column(database, oldWords);
        assertThat(wording)
                .containsExactly("First rating", "Changed rating", "First answer", "Changed answer", "Changed answer");

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, oldWords)).isEqualTo(wording);
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT right(id::text, 1) || ':' || coalesce(right(answer_id::text, 1), '-') || ':'
                           || coalesce(to_char(answered_at AT TIME ZONE 'UTC', 'HH24:MI'), '-') || ':'
                           || to_char(rated_at AT TIME ZONE 'UTC', 'HH24:MI')
                    FROM feedback_response WHERE workspace_id = 990001 ORDER BY id
                    """))
                    .containsExactly(
                            "1:-:-:14:01", "2:-:-:14:02", "3:3:14:03:14:02", "4:4:14:04:14:02", "5:4:14:04:14:05");
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT right(id::text, 1) || ':' || state || ':' || (seen_at IS NOT NULL)::text
                    FROM feedback WHERE workspace_id = 990001 ORDER BY id
                    """))
                    .containsExactly("1:DELIVERED:true", "2:READY:false");
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT note FROM feedback_decision WHERE workspace_id = 990001
                    """)).containsExactly("Withdrawn after the response");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
                    UPDATE feedback_response SET comment = 'Rewrite' WHERE workspace_id = 990001
                    """))
                    .hasStackTraceContaining("feedback history is append-only");

            PracticeMigrationFixture.execute(database, """
                    SET session_replication_role = replica;
                    INSERT INTO feedback_response (id,workspace_id,feedback_id,usefulness,rating_note)
                    VALUES ('00000000-0000-0000-0000-000000990026', 990001,
                            '00000000-0000-0000-0000-000000990001', 'HELPFUL', 'A new rating note');
                    SET session_replication_role = DEFAULT;
                    """);
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("The older schema cannot store separate rating notes.");
            liquibase.getDatabase().rollback();
            PracticeMigrationFixture.execute(database, """
                    DELETE FROM feedback_response WHERE id = '00000000-0000-0000-0000-000000990026'
                    """);
            PracticeMigrationFixture.execute(database, """
                    SET session_replication_role = replica;
                    INSERT INTO mentoring_plan_seen (account_id, plan_id, version, workspace_id)
                    VALUES (990003, '00000000-0000-0000-0000-000000990040', 1, 990001);
                    RESET session_replication_role;
                    """);
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("The older schema cannot store Home read records.");
            liquibase.getDatabase().rollback();
            PracticeMigrationFixture.execute(database, """
                    DELETE FROM mentoring_plan_seen WHERE workspace_id = 990001;
                    SET session_replication_role = replica;
                    INSERT INTO person_data_request
                        (id, completed_json, counts_json, created_at, expires_at, state, version)
                    VALUES ('00000000-0000-0000-0000-000000990050', '{"mentoring_plan_seen":[]}', '{}',
                            now(), now(), 'COMPLETE', 0);
                    RESET session_replication_role;
                    """);
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("Restore the verified pre-upgrade backup.");
            liquibase.getDatabase().rollback();
            PracticeMigrationFixture.execute(database, """
                    DELETE FROM person_data_request WHERE id = '00000000-0000-0000-0000-000000990050'
                    """);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, oldWords)).isEqualTo(wording);
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT to_regclass('public.mentoring_plan_seen') IS NULL
                    """)).containsExactly("t");
        }
    }
}
