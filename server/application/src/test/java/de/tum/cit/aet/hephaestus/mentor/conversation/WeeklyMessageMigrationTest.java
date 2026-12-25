package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("database")
class WeeklyMessageMigrationTest {
    private static final String CHANGELOG = "-refactor-no-weekly-check-in.xml";

    @Test
    void shouldKeepTheMessageAndItsOriginalExpiryAndEndWaitingWorkWithoutSendingIt() throws Exception {
        String name = "weekly_message_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        var jdbc = new JdbcTemplate(source);
        UUID conversation = UUID.randomUUID();
        UUID message = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        UUID turn = UUID.randomUUID();
        jdbc.execute("""
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                VALUES (1, 'weekly', 'Weekly', 'weekly', 'ORG', 'ACTIVE');
                INSERT INTO account (id, display_name) VALUES (1, 'Developer');
                """);
        jdbc.update("""
                INSERT INTO conversation (id, created_at, last_activity_at, account_id, workspace_id)
                VALUES (?, now(), now(), 1, 1)
                """, conversation);
        jdbc.update("""
                INSERT INTO conversation_entry(id, conversation_id, created_at, kind, payload, seq, surface, text,
                    search_text, workspace_id, account_id)
                VALUES (?, ?, '2026-01-02T09:00:00Z', 'DIGEST', '{"weekStart":"2025-12-29"}', 1, 'SYSTEM',
                    'Your week in review', 'Your week in review', 1, 1)
                """, message, conversation);
        jdbc.update("""
                INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key)
                VALUES (?, 1, 'DIGEST', 'BACKGROUND', ?)
                """, run, "conversation:" + conversation);
        jdbc.update("""
                WITH pending AS (
                    INSERT INTO conversation_turn(id, conversation_id, workspace_id, account_id, run_id, created_at,
                        request_id, surface, status)
                    VALUES (?, ?, 1, 1, ?, now(), 'pending', 'SYSTEM', 'QUEUED') RETURNING id, conversation_id)
                INSERT INTO conversation_entry(id, conversation_id, turn_id, created_at, kind, seq, surface, text,
                    workspace_id, account_id)
                SELECT ?, conversation_id, id, now(), 'DIGEST', 2, 'SYSTEM', 'Waiting', 1, 1 FROM pending
                """, turn, conversation, run, UUID.randomUUID());

        PostgreSQLTestContainer.migrateDatabase(database, "prod");

        assertThat(jdbc.queryForMap("""
                SELECT kind, text, search_text, created_at, created_at + interval '400 days' AS expires, payload
                FROM conversation_entry WHERE id = ?
                """, message))
                .containsEntry("kind", "ANSWER")
                .containsEntry("text", "Your week in review")
                .containsEntry("search_text", "Your week in review")
                .containsEntry("created_at", Timestamp.from(Instant.parse("2026-01-02T09:00:00Z")))
                .containsEntry("expires", Timestamp.from(Instant.parse("2027-02-06T09:00:00Z")))
                .containsEntry("payload", null);
        assertThat(jdbc.queryForMap("""
                SELECT t.status, r.kind, r.state, r.stop_reason FROM conversation_turn t JOIN agent_run r ON r.id=t.run_id
                WHERE t.id = ?
                """, turn))
                .containsEntry("status", "STOPPED")
                .containsEntry("kind", "TURN")
                .containsEntry("state", "ENDED")
                .containsEntry("stop_reason", "CANCELLED");
        assertThat(jdbc.queryForList(
                        "SELECT e.id FROM conversation_entry e WHERE e.conversation_id = ? AND "
                                + ConversationEntryRepository.SHOWN,
                        UUID.class,
                        conversation))
                .containsExactly(message);
        assertThatThrownBy(() -> jdbc.update("UPDATE conversation_entry SET kind = 'DIGEST' WHERE id = ?", message))
                .hasMessageContaining("chk_conversation_entry_kind");
    }
}
