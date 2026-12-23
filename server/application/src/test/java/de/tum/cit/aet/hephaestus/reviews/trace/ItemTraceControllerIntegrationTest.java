package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class ItemTraceControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    private String body(String path) {
        return Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    void traceIsRootedInTheItemLedger() {
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        get("/practices/items/" + r.getItemId() + "/trace")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(r.getItemId()));
    }

    @Test
    void shouldShowTheInheritedModeWhenTheWorkspaceHasNoDefault(@Autowired JdbcTemplate jdbc) {
        String path = "/practices/items/" + scenario.item().getId() + "/trace";
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices[0].practiceSlug")
                .isEqualTo(scenario.practice().getSlug())
                .jsonPath("$.practices[0].feedbackMode")
                .isEqualTo("AUTOMATIC");

        long workspace = scenario.workspace().getId();
        var group = jdbc.queryForObject(
                "INSERT INTO practice_group(workspace_id,slug,name,feedback_mode) VALUES (?, 'trace','Trace','OFF') RETURNING id",
                Long.class,
                workspace);
        jdbc.update(
                "UPDATE practice SET group_id=? WHERE workspace_id=? AND id=?",
                group,
                workspace,
                scenario.practice().getId());
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices[0].feedbackMode")
                .isEqualTo("OFF");
    }

    /** The other causes store another state and another time, and an event without consent waits before it expires. */
    @Test
    void shouldShowStaffTheSameEventWhetherOrNotAPersonsSettingKeptItFromAReview(@Autowired JdbcTemplate jdbc) {
        var workspace = scenario.workspace().getId();
        var item = scenario.item().getId();
        var event = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by,state,reason,decided_at)"
                        + " VALUES (?,?,?,'scm.pull_request.updated','trace-v1',now(),'WEBHOOK','WAITING','MODEL_UNAVAILABLE',now())",
                event,
                workspace,
                item);
        String path = "/practices/items/" + item + "/trace";
        assertThat(body(path)).contains("\"state\":\"WAITING\"", "MODEL_UNAVAILABLE");

        var shown = new ArrayList<String>();
        for (var stored : List.of(
                List.of("WAITING", "CONSENT_WITHHELD", "1"),
                List.of("WAITING", "CONSENT_WITHHELD", "2"),
                List.of("EXPIRED", "CONSENT_WITHHELD", "3"),
                List.of("WITHHELD", "MEMBER_AI_DECLINED", "4"),
                List.of("WITHHELD", "NO_ACTIVE_PRACTICE", "5"))) {
            assertThat(jdbc.update(
                            "UPDATE item_event SET state=?,reason=?,decided_at=now()+make_interval(mins => ?)"
                                    + " WHERE workspace_id=? AND id=?",
                            stored.get(0),
                            stored.get(1),
                            Integer.parseInt(stored.get(2)),
                            workspace,
                            event))
                    .isEqualTo(1);
            shown.add(body(path));
        }

        assertThat(shown).containsOnly(shown.getLast());
        assertThat(shown.getLast()).contains(event.toString(), "\"state\":\"WITHHELD\"", "NO_ACTIVE_PRACTICE");
    }

    @Test
    void foreignItemIsNotFound() {
        var other = data.scenario();
        get("/practices/items/" + other.item().getId() + "/trace")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void ownTraceNeedsAReviewFromTheSelectedItem() {
        var r = data.result(data.scenario(), ResultOutcome.MET, Instant.now());
        get("/practices/items/" + scenario.item().getId() + "/own-trace?reviewId=" + r.getReviewId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }
}
