package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * #5277 P5: a turn from before documents were bound to their basis that holds a copying tool result and no
 * {@code outline_context} gets every Outline instance and team of its workspace, so a person's erasure selects it by the
 * person's Outline identity. A turn without such a result, and a turn that already names its sources, stay as they were.
 * The data correction stops a rollback.
 */
@Tag("database")
class OutlineContextBackfillMigrationTest {

    private static final String CHANGELOG = "-fix-outline-person-erasure-by-edges.xml";
    private static final String COPYING = "00000000-0000-0000-0000-000000978053";
    private static final String QUIET = "00000000-0000-0000-0000-000000978153";
    private static final String NAMED = "00000000-0000-0000-0000-000000978253";
    private static final String NAMED_CONTEXT = "[{\"origin\": \"https://named.example.test\", \"team\": \"named\"}]";

    @Test
    void shouldNameTheWorkspacesOutlineOnlyForAnEarlierTurnThatCopiedAndNamedNothing() throws Exception {
        String name = "outline_context_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        NativePracticeFixture.seedFeedbackParent(owner);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO connection(id,workspace_id,kind,instance_key,state,config,outline_origin)
            VALUES(978301,978001,'OUTLINE','team-a','ACTIVE',
                '{"type":"OUTLINE","serverUrl":"https://wiki.example.test"}','https://wiki.example.test'),
              (978302,978001,'OUTLINE','team-b','UNINSTALLED',
                '{"type":"OUTLINE","serverUrl":"https://docs.example.test"}','https://docs.example.test'),
              (978303,978001,'OUTLINE',NULL,'UNINSTALLED',
                '{"type":"OUTLINE","serverUrl":"https://notes.example.test"}','https://notes.example.test');
            """);
        endedTurn(owner, QUIET, "00000000-0000-0000-0000-000000978158", 2);
        endedTurn(owner, NAMED, "00000000-0000-0000-0000-000000978258", 3);
        PracticeMigrationFixture.execute(
                owner,
                "UPDATE conversation_turn SET outline_context='" + NAMED_CONTEXT + "'::jsonb WHERE id='" + NAMED + "'");
        toolResult(owner, "00000000-0000-0000-0000-000000978054", COPYING, 10, "read");
        toolResult(owner, "00000000-0000-0000-0000-000000978154", QUIET, 11, "show_feedback");
        toolResult(owner, "00000000-0000-0000-0000-000000978254", NAMED, 12, "bash");

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(owner, sources(COPYING)))
                    .as("the copying turn names every Outline instance and team of its workspace, an empty team too")
                    .containsExactly(
                            "https://docs.example.test team-b",
                            "https://notes.example.test ",
                            "https://wiki.example.test team-a");
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT outline_context IS NULL FROM conversation_turn WHERE id='" + QUIET + "'"))
                    .as("a turn whose results copy no one's data names nothing")
                    .containsExactly("t");
            assertThat(PracticeMigrationFixture.column(owner, sources(NAMED)))
                    .as("a turn that already names its sources keeps them")
                    .containsExactly("https://named.example.test named");

            assertThatThrownBy(() -> liquibase.rollback(1, new Contexts("prod"), new LabelExpression()))
                    .as("the data correction cannot be rolled back")
                    .isInstanceOf(LiquibaseException.class);
        }
    }

    private static String sources(String turn) {
        return "SELECT s ->> 'origin' || ' ' || (s ->> 'team') FROM conversation_turn t,"
                + " jsonb_array_elements(t.outline_context) s WHERE t.id='" + turn + "' ORDER BY 1";
    }

    /** A finished turn of the seeded conversation with its own ended run. */
    private static void endedTurn(PostgreSQLTestContainer.TestDatabase database, String turn, String run, int ordinal) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,lease_epoch,available_at,
                 start_within_seconds,created_at,started_at,ended_at,stop_reason)
                VALUES('%1$s',978001,'TURN','INTERACTIVE','conversation:00000000-0000-0000-0000-000000978051','ENDED',
                 0,1,'2026-01-01T00:00:00Z',180,'2026-01-01T00:00:00Z','2026-01-01T00:00:00Z','2026-01-01T00:01:00Z',
                 'COMPLETED');
                INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,attempt,
                 run_id,started_at,finished_at,created_at)
                VALUES('%2$s',978001,'00000000-0000-0000-0000-000000978051',978003,'native-turn-%3$d','DONE','APP',1,
                 '%1$s','2026-01-01T00:00:00Z','2026-01-01T00:01:00Z','2026-01-01T00:00:00Z');
                """.formatted(run, turn, ordinal));
    }

    private static void toolResult(
            PostgreSQLTestContainer.TestDatabase database, String entry, String turn, int seq, String tool) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,kind,surface,text,payload,
                 turn_id,created_at)
                VALUES('%1$s',978001,'00000000-0000-0000-0000-000000978051',978003,%3$d,'TOOL_RESULT','APP','',
                 '{"type":"message","id":"r%3$d","message":{"role":"toolResult","toolCallId":"call-%3$d",
                 "toolName":"%4$s","isError":false,"content":[{"type":"text","text":"Read."}]}}'::jsonb,
                 '%2$s','2026-01-01T00:00:30Z');
                """.formatted(entry, turn, seq, tool));
    }
}
