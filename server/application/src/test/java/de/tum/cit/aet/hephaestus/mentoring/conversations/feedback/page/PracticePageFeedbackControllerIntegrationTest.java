package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.AbstractFeedbackIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class PracticePageFeedbackControllerIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Autowired
    WebTestClient client;

    /** The plan rows are workspace rows, which the application's role reads only for a bound workspace. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    String route() {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/practice-page";
    }

    @Test
    @WithAdminUser
    void shouldReturnAnEmptyPageForAPlannedEntryWithoutInventingAReceipt() {
        var check = negativeCheck();
        var problem = findings.findSeen(workspace.getId(), List.of(check.getId()))
                .getFirst()
                .requireProblemId();
        owner.update("""
                INSERT INTO item_news_head(item_id, workspace_id, n, revision) VALUES (?, ?, 1, 'r1')
                ON CONFLICT (item_id) DO NOTHING
                """, itemId, workspace.getId());
        owner.update("""
                INSERT INTO feedback_delivery_problem
                    (item_id, workspace_id, problem_id, state, version, revision,
                     finding_version_id, review_id, said_at, severity, places, names)
                VALUES (?, ?, ?, 'OPEN', 1, 'r1', gen_random_uuid(), gen_random_uuid(), now(), 'MAJOR', '{}', '{}')
                """, itemId, workspace.getId(), problem);
        owner.update("""
                INSERT INTO feedback_delivery
                    (item_id, workspace_id, problem_id, person, account_id, place, state, owes, took_back, unsure,
                     elsewhere)
                VALUES (?, ?, ?, ?, ?, 'WORK', 'PLANNED', false, false, false, false)
                """, itemId, workspace.getId(), problem, Long.toString(developerId), developerId);

        client.get()
                .uri(route())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .json("[]");

        assertThat(owner.queryForList("""
                        SELECT state FROM feedback_delivery
                        WHERE item_id = ? AND problem_id = ? AND receipt IS NULL AND delivered_at IS NULL
                        """, String.class, itemId, problem)).containsExactly("PLANNED");
    }

    @Test
    void shouldRequireAuthenticationForThePracticePage() {
        client.get().uri(route()).exchange().expectStatus().isUnauthorized().expectBody(Void.class);
    }
}
