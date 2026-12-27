package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** An admitted team question ends without posting a new answer, even while a worker holds its lease. */
@Tag("database")
class TeamQuestionMigrationTest {
    private static final String CHANGELOG = "-refactor-team-review-results.xml";

    @Test
    void shouldCloseWaitingAndLeasedQuestionsAndKeepAnEarlierAnswer() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password()));
        jdbc.execute(file("seed"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM mentor_request WHERE workspace_id = 976101 AND state IN ('OPEN', 'RUNNING')",
                        Long.class))
                .isEqualTo(2L);

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        jdbc.execute(file("expect"));
        assertThat(jdbc.queryForObject(
                        "SELECT to_regprocedure('public.admit_team_advice_source()') IS NULL", Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT to_regprocedure('public.admit_team_decision()') IS NULL", Boolean.class))
                .isTrue();
    }

    @Test
    void shouldAcceptTheSeedAfterRetirement() throws Exception {
        var owner = database();
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password()));
        jdbc.execute(file("seed"));
        jdbc.execute(file("expect"));
    }

    private static PostgreSQLTestContainer.TestDatabase database() {
        String name = "team_question_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private static String file(String part) throws Exception {
        try (var input = Objects.requireNonNull(TeamQuestionMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/team-questions." + part + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
