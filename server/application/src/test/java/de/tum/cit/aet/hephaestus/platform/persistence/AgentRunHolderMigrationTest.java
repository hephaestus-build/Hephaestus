package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** The migration that gives each run a holder: old rows stay in sandboxes, and only a personal answer runs placeless. */
@Tag("database")
class AgentRunHolderMigrationTest {

    @Test
    void shouldKeepOldDraftsInSandboxesAndReservePersonalPlacesForServerAnswers() throws Exception {
        String changelog = "-cycle-a-agent-run-holder.xml";
        String name = "agent_run_holder_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", changelog);
        var source = new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password());
        var jdbc = new JdbcTemplate(source);
        UUID draft = UUID.randomUUID();
        String draftKey = "draft:" + UUID.randomUUID() + ":1";
        String oldWriter = """
                INSERT INTO agent_run(id, kind, band, concurrency_key, deadline)
                VALUES (?, 'DRAFT_REPORT', 'BACKGROUND', ?, now() + interval '1 hour')
                """;
        jdbc.update(oldWriter, draft, draftKey);

        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", changelog);
            UUID later = UUID.randomUUID();
            jdbc.update(oldWriter, later, "draft:" + UUID.randomUUID() + ":1");
            for (UUID id : List.of(draft, later)) {
                assertThat(jdbc.queryForObject("SELECT holder FROM agent_run WHERE id = ?", String.class, id))
                        .isEqualTo("SANDBOX");
            }

            String place = "place:" + UUID.randomUUID();
            String insert = """
                    INSERT INTO agent_run(id, holder, kind, band, concurrency_key, deadline, authorization_stamp)
                    VALUES (?, ?, ?, 'INTERACTIVE', ?, now() + interval '1 hour', CAST(? AS jsonb))
                    """;
            String account = "{\"account\":7}";
            String workspace = "{\"workspace\":0}";
            UUID answer = UUID.randomUUID();
            assertThat(jdbc.update(insert, answer, "SERVER", "ANSWER", place, account))
                    .isOne();
            assertThatThrownBy(
                            () -> jdbc.update(insert, UUID.randomUUID(), "SERVER", "DRAFT_REPORT", draftKey, account))
                    .hasMessageContaining("ck_agent_run_kind");
            assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), "SANDBOX", "ANSWER", place, workspace))
                    .hasMessageContaining("ck_agent_run_kind");
            assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), "SERVER", "FEEDBACK", place, account))
                    .hasMessageContaining("ck_agent_run_scope");
            assertThatThrownBy(
                            () -> jdbc.update(insert, UUID.randomUUID(), "SERVER", "ANSWER", "place:broken", account))
                    .hasMessageContaining("ck_agent_run_scope");
            assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), "SERVER", "ANSWER", draftKey, account))
                    .hasMessageContaining("ck_agent_run_scope");
            assertThatThrownBy(() -> jdbc.update("UPDATE agent_run SET deadline = NULL WHERE id = ?", answer))
                    .hasMessageContaining("ck_agent_run_scope");
            for (String invalid : List.of(
                    workspace,
                    "{}",
                    "{\"account\":7,\"workspace\":0}",
                    "{\"account\":-1}",
                    "{\"account\":9223372036854775808}",
                    "{\"account\":\"7\"}")) {
                assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), "SERVER", "ANSWER", place, invalid))
                        .hasMessageContaining("ck_agent_run_authorization_stamp");
            }
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO agent_sandbox(id, kind, subject_key, claim_name, shutdown_at)
                    VALUES (gen_random_uuid(), 'CONVERSATION', ?, 'personal', now() + interval '1 hour')
                    """, place)).hasMessageContaining("ck_agent_sandbox_scope");

            jdbc.update("DELETE FROM agent_run WHERE id = ?", answer);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", changelog);
            assertThat(jdbc.update("UPDATE agent_run SET available_at = now() WHERE id = ?", draft))
                    .isOne();
            assertThat(jdbc.queryForObject("SELECT concurrency_key FROM agent_run WHERE id = ?", String.class, draft))
                    .isEqualTo(draftKey);
        }
    }
}
