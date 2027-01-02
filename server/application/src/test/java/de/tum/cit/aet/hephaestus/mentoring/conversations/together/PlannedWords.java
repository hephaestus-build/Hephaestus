package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A problem in the feedback plan of an item, with the place and the names that the plan copied out of the statement of a
 * check, and one entry that says who was told. A test reads it after the check is gone.
 */
public record PlannedWords(long itemId, UUID problemId) {
    private static JdbcTemplate owner() {
        return PostgreSQLTestContainer.ownerJdbc();
    }

    /** Plans the first problem that the check says something about. */
    public static PlannedWords of(UUID checkId) {
        var owner = owner();
        var seen = owner.queryForMap("""
                SELECT r.workspace_id, r.item_id, s.problem_id FROM review_check r JOIN finding s ON s.check_id = r.id
                WHERE r.id = ? ORDER BY s.position LIMIT 1
                """, checkId);
        long workspace = ((Number) Objects.requireNonNull(seen.get("workspace_id"))).longValue();
        long item = ((Number) Objects.requireNonNull(seen.get("item_id"))).longValue();
        UUID problem = (UUID) Objects.requireNonNull(seen.get("problem_id"));
        owner.update("""
                INSERT INTO item_news_head(item_id, workspace_id, n, revision) VALUES (?, ?, 3, 'r1')
                ON CONFLICT (item_id) DO NOTHING
                """, item, workspace);
        owner.update("""
                INSERT INTO feedback_delivery_problem
                    (item_id, workspace_id, problem_id, state, version, revision,
                     finding_version_id, review_id, said_at, severity, places, names)
                VALUES (?, ?, ?, 'OPEN', 1, 'r1', gen_random_uuid(), gen_random_uuid(), now(), 'MINOR', '{src/Login.java:12}', '{people-maya}')
                """, item, workspace, problem);
        owner.update("""
                INSERT INTO feedback_delivery
                    (item_id, workspace_id, problem_id, person, place, state, receipt, owes, took_back, unsure, elsewhere)
                VALUES (?, ?, ?, 'tool:7', 'WORK', 'SAID', 'comment-1', false, false, false, false)
                """, item, workspace, problem);
        return new PlannedWords(item, problem);
    }

    /** Whether the words are gone. The rest of the plan is as it was in both cases. */
    public boolean forgotten() {
        var problem = owner().queryForMap("""
                SELECT cardinality(p.places) + cardinality(p.names) AS words, p.state, p.version, h.n
                FROM feedback_delivery_problem p JOIN item_news_head h ON h.item_id = p.item_id
                WHERE p.item_id = ? AND p.problem_id = ?
                """, itemId, problemId);
        assertThat(problem).containsEntry("state", "OPEN").containsEntry("version", 1);
        assertThat(((Number) Objects.requireNonNull(problem.get("n"))).longValue())
                .as("an erasure of words is no news")
                .isEqualTo(3);
        assertThat(owner().queryForList(
                                "SELECT state || ' ' || receipt FROM feedback_delivery WHERE item_id = ? AND problem_id = ?",
                                String.class,
                                itemId,
                                problemId))
                .as("who was told")
                .isEqualTo(List.of("SAID comment-1"));
        return ((Number) Objects.requireNonNull(problem.get("words"))).intValue() == 0;
    }
}
