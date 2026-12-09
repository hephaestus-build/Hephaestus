package de.tum.cit.aet.hephaestus.practices.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.FlagCorrections;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ResultStore;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Autowired
    ResultRepository results;

    @Autowired
    ResultStore resultStore;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FlagCorrections corrections;

    @Autowired
    IdentityProviderRepository identityProviders;

    /** ADR 0125: no staff read names the developer of a result, and none selects a person. */
    @Test
    void adminsSeeNoDeveloperAndCannotSelectAPerson() {
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());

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
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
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
    void marksRecordActorWithoutEndingTheResult() {
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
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
        assertThat(results.findById(r.getId()).orElseThrow().getEndedAt()).isNull();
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
    void recordedProblemLedgerIncludesEndedResultsWhileOpenProblemsExcludeThem() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        assertThat(resultStore.endCurrent(
                        scenario.workspace().getId(),
                        scenario.item().getId(),
                        ResultEndReason.WORK_CHANGED,
                        Instant.now()))
                .isEqualTo(1);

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
        var older = data.result(scenario, ResultOutcome.NOT_MET, Instant.parse("2026-10-12T00:00:00Z"));
        data.end(older, Instant.parse("2026-10-13T00:00:00Z"));
        var newer = data.result(scenario, ResultOutcome.NOT_MET, Instant.parse("2026-10-14T00:00:00Z"));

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

    /**
     * ADR 0164, amendment of 2026-12-05: a private disagreement is the developer's alone. No staff route returns its
     * text, its time or that it exists, and no filter selects by it.
     */
    @Test
    void shouldReturnNoTraceOfAPrivateDisagreementOnAnyStaffRoute() {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var result = data.result(scenario, ResultOutcome.NOT_MET, now);
        var old = data.result(data.onOtherWork(scenario), ResultOutcome.NOT_MET, now);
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

    @Test
    void shouldShowOnlyTheFlagToItsNamedReaderInTheDrawerAndLists() {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var result = data.result(scenario, ResultOutcome.NOT_MET, now);
        String privateReason = "A private explanation of the disagreement.";
        UUID feedback = disagree(result, privateReason, now);
        // A flag write must pass the person-data fence for a native identity.
        var provider = IdentityProviderFixtures.gitHub(identityProviders);
        String subject = Long.toString(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        assertThat(jdbc.sql("""
            INSERT INTO identity(account_id, provider_id, provider_user_key, linked_via)
            VALUES (:account, :provider, :subject, 'MANUAL')
            """)
                        .param("account", scenarioAccountId)
                        .param("provider", Objects.requireNonNull(provider.getId()))
                        .param("subject", subject)
                        .update())
                .as("the sender's linked identity")
                .isOne();
        long namedAdmin =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        jdbc.sql("UPDATE membership SET role='ADMIN' WHERE workspace_id=:ws AND account_id=:reader")
                .param("ws", scenario.workspace().getId())
                .param("reader", namedAdmin)
                .update();
        http.put()
                .uri(root() + "/practices/feedback/" + feedback + "/flag")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .bodyValue(Map.of(
                        "note",
                        "Check the linked file.",
                        "readerIds",
                        List.of(Long.toString(scenarioAccountId), Long.toString(namedAdmin))))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        long newcomer =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        jdbc.sql("UPDATE membership SET role='ADMIN' WHERE workspace_id=:ws AND account_id=:reader")
                .param("ws", scenario.workspace().getId())
                .param("reader", newcomer)
                .update();
        assertThat(corrections.inCorrection(scenario.workspace().getId(), namedAdmin, List.of(result.getId())))
                .containsExactly(new FlagCorrections.CorrectionScope(result.getId(), null));
        assertThat(corrections.inCorrection(scenario.workspace().getId(), newcomer, List.of(result.getId())))
                .isEmpty();

        var drawer = "/practices/reviews/results/" + result.getId();
        get(drawer)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.flags[0].note")
                .isEqualTo("Check the linked file.")
                .jsonPath("$.flags[0].destination")
                .isEqualTo("PRACTICE_PAGE")
                .jsonPath("$.flags[0].flaggedAt")
                .exists()
                .jsonPath("$.flags[0].accountId")
                .doesNotExist()
                .jsonPath("$.flags[0].feedbackId")
                .doesNotExist()
                .jsonPath("$.disagreements")
                .doesNotExist();
        assertThat(get(drawer)
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .doesNotContain(privateReason);
        getAs(drawer, namedAdmin)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.flags[0].note")
                .isEqualTo("Check the linked file.");
        getAs(drawer, newcomer)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.flags")
                .isEmpty();
        for (String list : List.of(
                "/practices/reviews/results?itemId=" + result.getItemId(),
                "/practices/reviews/problems?openOnly=false&resultId=" + result.getId())) {
            get(list + "&flagged=true")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content[0].flaggedAt")
                    .exists()
                    .jsonPath("$.content[0].disagreedAt")
                    .doesNotExist();
            getAs(list + "&flagged=true", newcomer)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content")
                    .isEmpty();
            getAs(list + "&flagged=false", newcomer)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content[0].flaggedAt")
                    .doesNotExist();
        }
    }

    private WebTestClient.ResponseSpec getAs(String path, long accountId) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + accountId))
                .exchange();
    }

    private UUID disagree(Result result, String explanation, Instant at) {
        var feedback = UUID.randomUUID();
        long ws = scenario.workspace().getId();
        jdbc.sql("INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,"
                        + "created_at,delivered_at) VALUES(:id,:ws,:review,:item,:developer,'PRACTICE_PAGE','DELIVERED',"
                        + "'Private page text.',:at,:at)")
                .param("id", feedback)
                .param("ws", ws)
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", result.getDeveloperId())
                .param("at", Timestamp.from(at))
                .update();
        jdbc.sql("INSERT INTO feedback_basis(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(:id,:ws,:feedback,:result,:developer,0)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedback)
                .param("result", result.getId())
                .param("developer", result.getDeveloperId())
                .update();
        jdbc.sql("INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,comment,created_at)"
                        + " VALUES(:id,:ws,:feedback,'DISAGREE',:comment,:at)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("feedback", feedback)
                .param("comment", explanation)
                .param("at", Timestamp.from(at))
                .update();
        return feedback;
    }

    @Test
    void foreignResultIsNotFound() {
        var r = data.result(data.scenario(), ResultOutcome.MET, Instant.now());
        get("/practices/reviews/results/" + r.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }
}
