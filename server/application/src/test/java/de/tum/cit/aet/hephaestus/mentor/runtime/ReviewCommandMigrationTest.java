package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("database")
class ReviewCommandMigrationTest {
    @Test
    void shouldWaitForAnEarlierReviewThatCanStillPostFeedback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "command_answer_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", "-refactor-command-answer-listener.xml");
        var jdbc = new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
        jdbc.update("""
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (981101, 'earlier-review', 'Earlier review', 'earlier-review', 'ORG', 'ACTIVE')
                """);
        jdbc.update("INSERT INTO account(id, display_name, status) VALUES (981102, 'Author', 'ACTIVE')");
        var seeds = new MentorReviewFixture(jdbc, 981102, 981101);
        var pending = seeds.sealed("WORK_PLACE");
        seeds.requestedByComment(pending.review());
        var _ = seeds.placeEvent(pending);
        var writing = seeds.sealed("MENTOR");
        seeds.requestedByComment(writing.review());
        var event = seeds.event(writing, "now()");
        var request = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline)
                VALUES (?, 981102, 'REVIEW', ?, ?, 981101, 1, 'OPEN', now(), now() + interval '1 hour')
                """, request, event, writing.review());
        jdbc.update("UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE id = ?", request, event);
        var done = seeds.sealed("LEGACY");
        seeds.requestedByComment(done.review());

        PostgreSQLTestContainer.migrateDatabase(database, "prod");

        assertThat(jdbc.queryForList(
                        "SELECT review_id FROM review_feedback WHERE workspace_id = 981101 AND audience = 'WORK' AND state = 'OPEN'",
                        UUID.class))
                .containsExactlyInAnyOrder(pending.review(), writing.review());
        assertThat(jdbc.queryForList(
                        "SELECT review_id FROM review_feedback WHERE workspace_id = 981101 AND audience = 'PERSON'"
                                + " AND account_id = 981102 AND state = 'OPEN'",
                        UUID.class))
                .containsExactly(writing.review());
    }
}
