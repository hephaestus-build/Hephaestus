package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

class PracticeReviewOutputControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return getAs(scenarioAccountId, path);
    }

    private WebTestClient.ResponseSpec getAs(long account, String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    @Autowired
    ResultRepository results;

    @Autowired
    JdbcClient jdbc;

    /** ADR 0125: no staff read names the developer of a result, and none selects a person. */
    @Test
    void adminsSeeNoDeveloperAndCannotSelectAPerson() {
        var r = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());

        get("/practices/reviews/results/" + r.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.person")
                .doesNotExist();
        // A person filter does not exist, so a person who wrote none of the results still sees this one listed.
        get("/practices/reviews/results?personId=" + (scenarioAccountId + 1_000_000))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(r.getId().toString())
                .jsonPath("$.content[0].person")
                .doesNotExist();
        get("/practices/reviews/problems?resultId=" + r.getId() + "&openOnly=false")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].person")
                .doesNotExist();
        for (var path : List.of(
                "/practices/reviews",
                "/practices/reviews/problems",
                "/practices/reviews/feedback",
                "/practices/reviews/feedback/locations",
                "/practices/reviews/feedback/reasons")) {
            get(path + "?personId=" + scenarioAccountId).expectStatus().isOk().expectBody(Void.class);
        }
    }

    @Test
    void adminSeesResultAndProblemLedger() {
        var r = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        get("/practices/reviews/results/" + r.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviewId")
                .isEqualTo(r.getReviewId().toString())
                .jsonPath("$.problems.length()")
                .isEqualTo(1)
                .jsonPath("$.currentness")
                .isEqualTo("UNVERIFIABLE")
                .jsonPath("$.unverifiableReason")
                .isEqualTo("RECORD_MISSING")
                .jsonPath("$.capturedAt")
                .isEmpty();
        get("/practices/reviews/problems?resultId=" + r.getId() + "&openOnly=false")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1);
    }

    @Test
    void marksRecordActorWhileTheAcceptedResultStillHolds() {
        var r = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        http.post()
                .uri(root() + "/practices/reviews/results/" + r.getId() + "/marks")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("kind", "ACCEPTED", "reason", "Intentional tradeoff"))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("ACCEPTED")
                .jsonPath("$.removedAt")
                .isEmpty();
        assertThat(results.findHolding(
                        r.getWorkspaceId(), r.getItemId(), r.getPracticeId(), r.getAboutAccountId(), r.getAboutRole()))
                .extracting(Result::getId)
                .containsExactly(r.getId());
        get("/practices/reviews/problems?openOnly=true")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
        get("/practices/reviews/problems?openOnly=false&accepted=true")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1);
    }

    @Test
    void recordedProblemLedgerIncludesReplacedResultsWhileOpenProblemsExcludeThem() {
        var result = data.operationalResult(
                scenario, ResultOutcome.NOT_MET, Instant.now().minusSeconds(60));
        data.operationalResult(scenario, ResultOutcome.MET, Instant.now());

        get("/practices/reviews/problems?openOnly=false&resultId=" + result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1);
        get("/practices/reviews/problems?openOnly=true&resultId=" + result.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
    }

    @Test
    void shouldListResultsAndProblemsOldestFirstWhenSortIsOldest() {
        var older = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.parse("2026-10-12T00:00:00Z"));
        var newer = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.parse("2026-10-14T00:00:00Z"));

        get("/practices/reviews/results")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(newer.getId().toString());
        get("/practices/reviews/results?sort=OLDEST")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(older.getId().toString())
                .jsonPath("$.content[1].id")
                .isEqualTo(newer.getId().toString());
        get("/practices/reviews/problems?openOnly=false")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].resultId")
                .isEqualTo(newer.getId().toString());
        get("/practices/reviews/problems?openOnly=false&sort=OLDEST")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].resultId")
                .isEqualTo(older.getId().toString())
                .jsonPath("$.content[1].resultId")
                .isEqualTo(newer.getId().toString());
    }

    /** ADR 0164, 2026-12-05. A disagreement never starts a staff correction. */
    @ParameterizedTest
    @ValueSource(ints = {29, 31})
    void shouldKeepADisagreementOnThePersonsOwnResultAtAnyAge(int days) {
        long ws = scenario.workspace().getId();
        var person = data.member(ws);
        long author = Objects.requireNonNull(person.getId());
        long other = Objects.requireNonNull(data.member(ws).getId());
        long admin = Objects.requireNonNull(data.member(ws).getId());
        jdbc.sql("UPDATE membership SET role='ADMIN' WHERE workspace_id=? AND account_id=?")
                .params(ws, admin)
                .update();
        var work = new Scenario(scenario.workspace(), person, scenario.practice(), scenario.item());
        var at = Instant.now().minus(Duration.ofDays(days)).truncatedTo(ChronoUnit.MICROS);
        var result = data.operationalResult(work, ResultOutcome.NOT_MET, at);
        disagree(result, "Private explanation.", at);
        String own = "/practices/results/" + result.getId();
        String staff = "/practices/reviews/results/" + result.getId();
        getAs(author, own)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback[0].response.resolution")
                .isEqualTo("DISAGREE")
                .jsonPath("$.feedback[0].response.comment")
                .isEqualTo("Private explanation.")
                .jsonPath("$.feedback[0].response.createdAt")
                .exists();
        for (long reader : List.of(author, other)) {
            getAs(reader, staff).expectStatus().isForbidden().expectBody(Void.class);
        }
        for (long reader : List.of(other, admin, scenarioAccountId)) {
            getAs(reader, own).expectStatus().isNotFound().expectBody(Void.class);
        }
        for (long reader : List.of(admin, scenarioAccountId)) {
            getAs(reader, staff)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.id")
                    .isEqualTo(result.getId().toString())
                    .jsonPath("$.disagreements")
                    .doesNotHaveJsonPath();
        }
    }

    @Test
    void shouldReturnTheSameResultsAndProblemsRegardlessOfTheFormerDisagreementFilter() {
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());
        disagree(result, "Private explanation.", Instant.now());
        for (String filter : List.of("", "&disagreed=true", "&disagreed=false")) {
            get("/practices/reviews/results?reviewId=" + result.getReviewId() + filter)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content[0].id")
                    .isEqualTo(result.getId().toString())
                    .jsonPath("$.content[0].disagreedAt")
                    .doesNotHaveJsonPath();
            // This fixture has no provider record, so its problem is in the ledger but not the open list.
            get("/practices/reviews/problems?openOnly=false&resultId=" + result.getId() + filter)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content[0].resultId")
                    .isEqualTo(result.getId().toString())
                    .jsonPath("$.content[0].disagreedAt")
                    .doesNotHaveJsonPath();
        }
        var problem = jdbc.sql("SELECT problem_id FROM sighting WHERE workspace_id=? AND result_id=?")
                .params(scenario.workspace().getId(), result.getId())
                .query(UUID.class)
                .single();
        get("/practices/reviews/problems/" + problem)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.disagreedAt")
                .doesNotHaveJsonPath();
    }

    @Test
    void shouldShowAProblemOfTheLastReviewWhenAnEarlierReviewWasRecordedLater() {
        var now = Instant.now();
        var last = data.operationalResult(scenario, ResultOutcome.NOT_MET, now.minusSeconds(30), now.minusSeconds(20));
        data.operationalResult(scenario, ResultOutcome.NOT_MET, now.minusSeconds(60), now.minusSeconds(10));
        var problem = jdbc.sql("SELECT problem_id FROM sighting WHERE workspace_id=? GROUP BY problem_id"
                        + " HAVING count(*)=2")
                .param(scenario.workspace().getId())
                .query(UUID.class)
                .single();
        get("/practices/reviews/problems/" + problem)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resultId")
                .isEqualTo(last.getId().toString());
    }

    /**
     * ADR 0164, amendment of 2026-12-05: a private disagreement is the developer's alone. No staff route returns its
     * text, its time or that it exists, and no filter selects by it.
     */
    @Test
    void shouldReturnNoTraceOfAPrivateDisagreementOnAnyStaffRoute() {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        // Staff read only operational findings, so an operational result is the case with a body to search.
        var result = data.operationalResult(scenario, ResultOutcome.NOT_MET, now);
        var old = data.operationalResult(data.onOtherWork(scenario), ResultOutcome.NOT_MET, now);
        String explanation = "SENTINEL_PRIVATE_DISAGREEMENT_" + UUID.randomUUID();
        disagree(result, explanation, now.minus(Duration.ofMinutes(1)));
        // Older than the 30 days in which staff once read the reason: then they read its time.
        disagree(old, explanation, now.minus(Duration.ofDays(31)));

        for (var disagreed : List.of(result, old)) {
            for (String path : List.of(
                    "/practices/reviews/results/" + disagreed.getId(),
                    "/practices/reviews/results?itemId=" + disagreed.getItemId(),
                    "/practices/reviews/problems?openOnly=false&resultId=" + disagreed.getId())) {
                String body = get(path)
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody();
                assertThat(body)
                        .as(path)
                        .isNotNull()
                        .doesNotContain(explanation)
                        .doesNotContainIgnoringCase("disagree");
            }
        }
        // The filter is gone: a disagreed=false that still selected would leave this result out.
        get("/practices/reviews/results?disagreed=false&itemId=" + result.getItemId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[?(@.id == '%s')]".formatted(result.getId()))
                .exists();
    }

    private void disagree(Result result, String explanation, Instant at) {
        var feedback = UUID.randomUUID();
        long ws = scenario.workspace().getId();
        jdbc.sql(
                        "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                                + "created_at,delivered_at) VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'PRACTICE_PAGE','DELIVERED',"
                                + "'Private page text.',:at,:at)")
                .param("id", feedback)
                .param("ws", ws)
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", result.getAboutAccountId())
                .param("at", Timestamp.from(at))
                .update();
        jdbc.sql("INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(:id,:ws,:feedback,:result,:developer,0)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedback)
                .param("result", result.getId())
                .param("developer", result.getAboutAccountId())
                .update();
        jdbc.sql("INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,comment,created_at)"
                        + " VALUES(:id,:ws,:feedback,'DISAGREE',:comment,:at)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedback)
                .param("comment", explanation)
                .param("at", Timestamp.from(at))
                .update();
    }

    @Test
    void foreignResultIsNotFound() {
        var r = data.operationalResult(data.scenario(), ResultOutcome.MET, Instant.now());
        get("/practices/reviews/results/" + r.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }
}
