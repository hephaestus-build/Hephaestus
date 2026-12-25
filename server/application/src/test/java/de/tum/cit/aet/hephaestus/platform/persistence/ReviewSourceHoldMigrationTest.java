package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** The rollback of the hold SOURCE frees the runs that have it, because the previous release does not know it. */
@Tag("database")
class ReviewSourceHoldMigrationTest {
    private static final String CONTEXT = "prod";
    private static final String CHANGELOG = "-feat-review-source-hold.xml";
    private static final String HOLD = "UPDATE agent_run SET hold_reason = ? WHERE id = ?";

    @Test
    void shouldFreeOnlyTheRunsThatWaitForTheirSourceOnRollbackAndApplyAgain() throws Exception {
        String name = "review_source_hold_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        var source = new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password());
        var jdbc = new JdbcTemplate(source);
        UUID waitsForBudget = run(jdbc);
        UUID waitsForSource = run(jdbc);
        jdbc.update(HOLD, "BUDGET", waitsForBudget);
        assertThatThrownBy(() -> jdbc.update(HOLD, "SOURCE", waitsForSource))
                .hasMessageContaining("ck_agent_run_hold_reason");
        var before = holdCheck(source);

        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            jdbc.update(HOLD, "SOURCE", waitsForSource);

            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(holds(jdbc, waitsForBudget)).containsExactly("BUDGET");
            assertThat(holds(jdbc, waitsForSource)).containsOnlyNulls();
            assertThat(holdCheck(source)).isEqualTo(before);

            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(jdbc.update(HOLD, "SOURCE", waitsForSource)).isOne();
        }
    }

    /** The check as the schema fingerprint shows it, so that a restored database and its rollback give one text. */
    private static String holdCheck(DriverManagerDataSource source) throws SQLException {
        try (var connection = source.getConnection()) {
            return SchemaFingerprint.of(connection).stream()
                    .filter(line -> line.startsWith("constraint|agent_run|ck_agent_run_hold_reason|"))
                    .findFirst()
                    .orElseThrow();
        }
    }

    private static UUID run(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_run(id, kind, band, concurrency_key, deadline)
                VALUES (?, 'DRAFT_REPORT', 'BACKGROUND', ?, now() + interval '1 hour')
                """, id, "draft:" + UUID.randomUUID() + ":1");
        return id;
    }

    private static List<@Nullable String> holds(JdbcTemplate jdbc, UUID id) {
        return jdbc.queryForList("SELECT hold_reason FROM agent_run WHERE id = ?", String.class, id);
    }
}
