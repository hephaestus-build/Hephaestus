package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** The commands that are open during the upgrade end, and the sends that they queued go on. */
@Tag("database")
class CardCommandEndMigrationTest {
    private static final String CHANGELOG = "-refactor-end-card-commands.xml";
    private static final String FEEDBACK = "00000000-0000-0000-0000-00000098070";

    private static final String COMMANDS = """
            SELECT right(operation_id::text, 1) || ' ' || command || ' ' || state || '|' || coalesce(reason, '') || '|'
                   || CASE WHEN settled_at IS NULL THEN 'open' WHEN settled_at = confirmed_at THEN 'kept' ELSE 'now' END
              FROM card_command ORDER BY operation_id""";

    @Test
    void shouldEndOnlyTheOpenCommandsAndLeaveTheirSendsAndDecisions() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "card_commands_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        for (int n = 1; n <= 5; n++) feedback(database, n);
        command(database, 1, "WITHDRAW", "'PENDING',NULL,NULL");
        command(database, 2, "POST_EXACT", "'PENDING',NULL,NULL");
        command(database, 3, "REQUEST_NEW_COPY", "'PENDING',NULL,NULL");
        command(database, 4, "WITHDRAW", "'DONE',NULL,timestamptz '2026-10-01T00:00:00Z'");
        command(database, 5, "POST_EXACT", "'REFUSED','DEADLINE',timestamptz '2026-10-01T00:00:00Z'");
        PracticeMigrationFixture.execute(database, """
                INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note)
                VALUES('00000000-0000-0000-0000-000000980721',978001,'%1$s1','WITHDRAW',978003,'Withdrawn.');
                INSERT INTO agent_action(id,workspace_id,kind,lane_key,idempotency_key,delivery_key,state,payload,
                                         subject_account_id,attempts,max_attempts,next_attempt_at,expires_at,
                                         created_at,updated_at,wanted,seen)
                VALUES('00000000-0000-0000-0000-000000980731',978001,'DELIVER_FEEDBACK','feedback:%1$s1',
                       'feedback:%1$s1:1:RETRACT','card-command-1','ADMITTED','{}',978003,2,8,now(),NULL,now(),now(),
                       'PRESENT','NOTHING'),
                      ('00000000-0000-0000-0000-000000980732',978001,'DELIVER_FEEDBACK','feedback:%1$s2',
                       'feedback:%1$s2:1:POST','card-command-2','ADMITTED','{}',978003,0,8,now(),
                       now() + interval '2 hours',now(),now(),'PRESENT','NOTHING');
                """.formatted(FEEDBACK));
        String kept = "SELECT to_jsonb(a)::text FROM agent_action a UNION ALL"
                + " SELECT to_jsonb(d)::text FROM feedback_decision d UNION ALL"
                + " SELECT to_jsonb(f)::text FROM feedback f ORDER BY 1";
        var before = PracticeMigrationFixture.column(database, kept);

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, COMMANDS))
                    .containsExactly(
                            "1 WITHDRAW ENDED||now",
                            "2 POST_EXACT ENDED||now",
                            "3 REQUEST_NEW_COPY ENDED||now",
                            "4 WITHDRAW DONE||kept",
                            "5 POST_EXACT REFUSED|DEADLINE|kept");
            assertThat(PracticeMigrationFixture.column(database, kept))
                    .hasSize(8)
                    .isEqualTo(before);
            assertThat(PracticeMigrationFixture.column(
                            database,
                            "SELECT convalidated::text FROM pg_constraint WHERE conname = 'ck_card_command_state'"))
                    .containsExactly("true");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE card_command SET state = 'PENDING', settled_at = NULL"))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_card_command_state");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, COMMANDS))
                    .containsExactly(
                            "1 WITHDRAW PENDING||open",
                            "2 POST_EXACT PENDING||open",
                            "3 REQUEST_NEW_COPY PENDING||open",
                            "4 WITHDRAW DONE||kept",
                            "5 POST_EXACT REFUSED|DEADLINE|kept");
        }
    }

    private static void feedback(TestDatabase database, int n) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,
                                     delivered_at)
                VALUES('%s%d',978001,'00000000-0000-0000-0000-000000978011',978006,978003,'PRACTICE_PAGE','DELIVERED',
                       'Explain the purpose.',now());
                """.formatted(FEEDBACK, n));
    }

    /** {@code facts}: state, reason and settled_at. */
    private static void command(TestDatabase database, int n, String command, String facts) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO card_command(operation_id,workspace_id,feedback_id,copy_feedback_id,command,state,reason,
                                         settled_at,confirmed_at)
                VALUES('00000000-0000-0000-0000-00000098071%1$d',978001,'%2$s%1$d','%2$s%1$d','%3$s',%4$s,
                       timestamptz '2026-10-01T00:00:00Z');
                """.formatted(n, FEEDBACK, command, facts));
    }
}
