package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What staff and the reviewed person read of the steps of a review, on work that Hephaestus may really read. */
class ReviewStepsReadIntegrationTest extends BaseIntegrationTest {
    private static final String WORDS = "SENTINEL_WORDS_OF_THE_WORK";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData pulls;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private ResultRepository results;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private Scenario scenario;
    private String admin;

    @BeforeEach
    void setUp() {
        scenario = pulls.of(data.scenario());
        admin = ReviewIntegrationData.memberToken(scenario);
    }

    @Test
    void shouldShowTheSameRowWhenOpenedAndKeepItsAnswerOutOfTheList() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var read = succeeded(review, "read");
        var listed = ok(steps(review)).path("calls").path(0);
        var opened = ok(step(review, read));
        assertThat(listed.path("id").asString()).isEqualTo(read.toString());
        assertThat(listed.path("contentState").asString()).isEqualTo("KEPT");
        assertThat(listed.path("label").asString()).isEqualTo("Read the work");
        assertThat(listed.toString()).doesNotContain(WORDS);
        listed.properties()
                .forEach(field -> assertThat(opened.path(field.getKey())).isEqualTo(field.getValue()));
        assertThat(opened.path("answer").path("quote").asString()).isEqualTo(WORDS);
    }

    @Test
    void shouldShowASharedAgentsCostAtItsWorkflowOnce() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var workflow = store(review, "workflow", ReviewStepView.State.SUCCEEDED, """
                {"asked":{"workflow":"review-work","practices":["first","second"],"people":[]},"answer":[]}
                """);
        var agent = succeeded(review, "agent");
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE review_step a SET kind='AGENT',model='STRONG',parent_id=w.id,evidence_copy_id=w.evidence_copy_id
                FROM review_step w WHERE a.workspace_id=w.workspace_id AND a.id=? AND w.id=?
                """, agent, workflow);
        owner.update("""
                INSERT INTO llm_usage_event (id,workspace_id,job_type,source_type,source_id,review_id,review_step_id,
                                             model_kind,started_at,occurred_at,pricing_state,cost_usd)
                VALUES (gen_random_uuid(),?,'REVIEW','REVIEW_JOB',?,?,?,'CHAT',now(),now(),'PRICED',0.01)
                """, workspace(scenario), review.jobId(), review.review().getId(), agent);

        var opened = ok(step(review, workflow));
        assertThat(new BigDecimal(opened.path("cost").path("costUsd").asString()))
                .isEqualByComparingTo("0.01");
        assertThat(opened.path("practiceSlugs").valueStream().map(JsonNode::asString))
                .containsExactly("first", "second");
        var child = ok(step(review, agent));
        assertThat(child.path("cost").isNull()).isTrue();
        assertThat(child.path("practiceSlugs")).isEqualTo(opened.path("practiceSlugs"));
    }

    @Test
    void shouldHideTheEvidenceLinkWhenItsCallContentIsGone() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var origin = succeeded(review, "read");
        var visible = succeeded(review, "visible");
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var place = """
                {"source":"scm.pull-request.diff","path":"example.ts","line":2,"endLine":2,
                 "change":"added","quote":"private words","call":"%s"}
                """.formatted(origin);
        var answer = "{\"answer\":" + place + ",\"places\":[" + place + "]}";
        owner.update("""
                UPDATE review_step s SET evidence_copy_id=other.evidence_copy_id,content=CAST(? AS jsonb)
                FROM review_step other WHERE s.id=? AND other.id=?
                """, answer, visible, origin);
        assertThat(ok(step(review, visible)).path("answer").path("call").asString())
                .isEqualTo(origin.toString());

        owner.update("UPDATE review_step SET content=NULL WHERE workspace_id=? AND id=?", workspace(scenario), origin);
        var opened = ok(step(review, visible));
        assertThat(opened.path("answer").has("call")).isFalse();
        assertThat(opened.path("places").path(0).has("call")).isFalse();
    }

    @Test
    void shouldKeepTheStepLinkAfterItsContentsAreDeleted() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var step = linkFailure(review);
        var failures = failures(review);
        assertThat(failures.path("total").asLong()).isOne();
        var shown = failures.path("steps").path(0);
        assertThat(shown.path("id").asString()).isEqualTo(step.toString());
        assertThat(shown.path("itemCount").asLong()).isOne();
        assertThat(shown.path("message").asString()).isEqualTo(WORDS);
        assertThat(shown.path("at").asString()).isEqualTo("workflow.ts:4:7");

        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE review_step SET asked_at=now()-interval '16 days', started_at=now()-interval '15 days'
                WHERE workspace_id=? AND id=?
                """, workspace(scenario), step);
        owner.queryForObject("SELECT public.expire_review_steps(now()-interval '14 days', 100)", Long.class);
        var cleared = failures(review).path("steps").path(0);
        assertThat(cleared.path("id").asString()).isEqualTo(step.toString());
        assertThat(cleared.path("reason").asString()).isEqualTo("MODEL_FAILED");
        assertThat(cleared.path("contentState").asString()).isEqualTo("DELETED");
        assertThat(cleared.has("message")).isFalse();
        assertThat(cleared.has("at")).isFalse();
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .update("DELETE FROM review_step WHERE workspace_id=? AND id=?", workspace(scenario), step))
                .isOne();
        assertThat(failures(review).isMissingNode()).isTrue();
        assertThat(jdbc.sql(
                                "SELECT failed_step_id IS NULL FROM review_item WHERE workspace_id=:ws AND review_id=:review")
                        .param("ws", workspace(scenario))
                        .param("review", review.review().getId())
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    void shouldRefuseALinkAcrossWorkspacesAndClearTheLinkWhenTheJobGoes() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var other = about(data.scenario(), ReviewAudience.OPERATIONAL);
        var foreign = linkFailure(other);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        assertThatThrownBy(() -> owner.update(
                        "UPDATE review_item SET failed_step_id=? WHERE workspace_id=? AND review_id=?",
                        foreign,
                        workspace(scenario),
                        review.review().getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_review_item_failed_step");
        linkFailure(review);
        assertThat(owner.update(
                        "DELETE FROM review_job WHERE workspace_id=? AND id=?", workspace(scenario), review.jobId()))
                .isOne();
        assertThat(owner.queryForList(
                        "SELECT failed_step_id FROM review_item WHERE workspace_id=? AND review_id=?",
                        UUID.class,
                        workspace(scenario),
                        review.review().getId()))
                .containsExactly((UUID) null);
    }

    private UUID linkFailure(ReviewAdmissionData.Pending review) {
        var step = store(review, "failed", ReviewStepView.State.FAILED, """
                {"failure":{"message":"%s","at":"workflow.ts:4:7"}}
                """.formatted(WORDS));
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                """
                UPDATE review_item SET failed_step_id=?,state='WITHHELD',reason='MODEL_UNAVAILABLE',attempted_at=now()
                WHERE workspace_id=? AND review_id=?
                """,
                                step,
                                workspace(review.scenario()),
                                review.review().getId()))
                .isOne();
        return step;
    }

    private JsonNode failures(ReviewAdmissionData.Pending review) {
        return ok("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/"
                        + review.review().getId())
                .path("practices")
                .path(0)
                .path("failures");
    }

    @Test
    void shouldShowNobodyTheStepsOfAPersonalReview() {
        var review = about(scenario, ReviewAudience.PERSONAL);
        var read = succeeded(review, "read");

        assertThat(ok(steps(review)).path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(ok(steps(review)).path("calls").isEmpty()).isTrue();
        notFound(step(review, read));
        linkFailure(review);
        assertThat(failures(review).isMissingNode()).isTrue();
    }

    @Test
    void shouldStillSayWhyAPersonalReviewFailed() {
        var review = about(scenario, ReviewAudience.PERSONAL);
        jdbc.sql("UPDATE review SET status='FAILED',stop_reason='PROVIDER_UNAVAILABLE',completed_at=now() WHERE id=:id")
                .param("id", review.review().getId())
                .update();

        var read = ok("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/"
                + review.review().getId());

        assertThat(read.path("status").asString()).isEqualTo("FAILED");
        assertThat(read.path("stopReason").asString()).isEqualTo("PROVIDER_UNAVAILABLE");
    }

    @Test
    void shouldNotKnowTheStepsOfTheReviewOfAnotherPersonOrWorkspace() {
        var person = data.member(workspace(scenario));
        var review = admissions.about(scenario, person.getId(), ReviewAudience.PERSONAL);
        succeeded(review, "read");
        var foreign = about(data.scenario(), ReviewAudience.PERSONAL);

        notFound(ownSteps(review));
        notFound(ownSteps(foreign));
        admin = "mock-jwt-member-" + data.member(workspace(scenario)).getId();
        notFound(ownSteps(review));

        admin = "mock-jwt-member-" + person.getId();
        ok(ownSteps(review));
        notFound(ownSteps(review).replaceAll("itemId=.*", "itemId=1"));
        jdbc.sql("UPDATE membership SET left_at=now() WHERE account_id=:person")
                .param("person", person.getId())
                .update();
        String page = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/items/"
                + scenario.item().getId() + "/own-trace?reviewId="
                + review.review().getId();
        var refused = get(page).expectBody(Void.class).returnResult().getStatus();
        assertThat(refused.is4xxClientError()).isTrue();
        get(ownSteps(review)).expectStatus().isEqualTo(refused).expectBody(Void.class);
    }

    @Test
    void shouldNotOpenTheContentsOnceTheWorkMayNotBeRead() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var read = succeeded(review, "read");
        var failed = linkFailure(review);
        assertThat(ok(step(review, read)).toString()).contains(WORDS);
        assertThat(ok(step(review, failed)).toString()).contains(WORDS);

        jdbc.sql("DELETE FROM repository_to_monitor WHERE workspace_id=:workspace")
                .param("workspace", scenario.workspace().getId())
                .update();

        assertThat(row(ok(steps(review)).path("calls").path(0))).isEqualTo(read + " SUCCEEDED null HIDDEN");
        assertNoContents(ok(step(review, read)));
        assertNoContents(ok(step(review, failed)));
        var hidden = failures(review).path("steps").path(0);
        assertThat(hidden.path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(hidden.has("message")).isFalse();
        assertThat(hidden.has("at")).isFalse();
    }

    @Test
    void shouldKeepTheContentsOfOnlyTheJobWhoseCopyNamesACoAuthorWithoutAi(@Autowired PracticeVersionService versions) {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var sibling = versions.create(new PracticeVersionService.NewPractice(
                workspace(scenario),
                "second-practice",
                scenario.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenario.account().getId()));
        admissions.assigned(review, sibling);
        var coAuthor = data.member(workspace(scenario));
        long provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .map(IdentityProvider::getId)
                .orElseThrow();
        var identity = new Identity();
        identity.setAccount(coAuthor);
        identity.setProviderId(provider);
        identity.setProviderUserKey("co-author-" + coAuthor.getId());
        identities.saveAndFlush(identity);
        var alone = review.jobId();
        var together = data.job(
                workspace(scenario),
                new ReviewAssignmentId(
                        review.review().getId(),
                        sibling.getId(),
                        scenario.item().getId()));
        ReviewStepFixtures.copied(workspace(scenario), together, """
                [{"providerType":"GITHUB","providerOrigin":"https://github.com","subject":"%s","madeChange":true}]
                """.formatted(identity.getProviderUserKey()), "[]");
        String content = """
                {"failure":{"message":"%s","at":"workflow.ts:4:7"}}
                """.formatted(WORDS);
        var first = ReviewStepFixtures.store(workspace(scenario), alone, "read", ReviewStepView.State.FAILED, content);
        var second =
                ReviewStepFixtures.store(workspace(scenario), together, "read", ReviewStepView.State.FAILED, content);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        assertThat(owner.update(
                        """
            UPDATE review_item SET state='WITHHELD',reason='MODEL_UNAVAILABLE',attempted_at=now(),
              job_id=CASE WHEN practice_id=? THEN ? ELSE ? END,
              failed_step_id=CASE WHEN practice_id=? THEN ? ELSE ? END
            WHERE workspace_id=? AND review_id=?
            """,
                        sibling.getId(),
                        together,
                        alone,
                        sibling.getId(),
                        second,
                        first,
                        workspace(scenario),
                        review.review().getId()))
                .isEqualTo(2);
        String steps = steps(review);
        assertThat(ok(steps).path("calls").valueStream().map(ReviewStepsReadIntegrationTest::row))
                .containsExactly(first + " FAILED MODEL_FAILED KEPT", second + " FAILED MODEL_FAILED KEPT");

        jdbc.sql("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=:id")
                .param("id", coAuthor.getId())
                .update();

        assertThat(ok(steps).path("calls").valueStream().map(ReviewStepsReadIntegrationTest::row))
                .containsExactly(first + " FAILED MODEL_FAILED KEPT", second + " FAILED MODEL_FAILED HIDDEN");
        assertThat(ok(steps + "/" + first).toString()).contains(WORDS);
        assertNoContents(ok(steps + "/" + second));
        var details = ok("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/"
                + review.review().getId());
        var failed = details.path("practices")
                .valueStream()
                .map(practice -> practice.at("/failures/steps/0"))
                .toList();
        assertThat(failed).hasSize(2);
        assertThat(failed.getFirst().path("id").asString()).isEqualTo(first.toString());
        assertThat(failed.getFirst().path("message").asString()).isEqualTo(WORDS);
        assertThat(failed.getLast().path("id").asString()).isEqualTo(second.toString());
        assertThat(failed.getLast().path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(failed.getLast().has("message")).isFalse();
        assertThat(failed.getLast().has("at")).isFalse();

        assertThat(owner.queryForObject(
                        "SELECT public.erase_review_steps(?, ARRAY[?])", Long.class, workspace(scenario), together))
                .isOne();
        var after = ok("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/"
                + review.review().getId());
        assertThat(after.at("/practices/0/failures/steps/0/id").asString()).isEqualTo(first.toString());
        assertThat(after.at("/practices/1/failures").isMissingNode()).isTrue();
    }

    @Test
    void shouldShowNoStepsOfABoardReviewToStaff() {
        var board = boards.review(
                scenario, Objects.requireNonNull(scenario.account().getId()), WORDS, Instant.now());
        var result = results.findByIdAndWorkspaceId(board.resultId(), workspace(scenario))
                .orElseThrow();
        var read = ReviewStepFixtures.store(
                workspace(scenario), data.job(result), "read", ReviewStepView.State.SUCCEEDED, null);
        String steps = steps(result.getReviewId());
        assertThat(ok(steps).path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(ok(steps).path("calls").isEmpty()).isTrue();
        notFound(steps + "/" + read);
    }

    @Test
    void shouldNotKnowAStepOfAnotherReviewOrWorkspaceOrOfTheTestOfAnotherAdmin() {
        var mine = about(scenario, ReviewAudience.OPERATIONAL);
        var own = succeeded(mine, "read");
        var other = about(data.onOtherWork(scenario), ReviewAudience.OPERATIONAL);
        var foreign = about(data.scenario(), ReviewAudience.OPERATIONAL);
        var trial = admissions.pending(scenario, Instant.now(), null, "trial-version", ReviewOrigin.TRIAL);
        var tried = succeeded(trial, "read");
        ok(step(mine, own));
        ok(step(trial, tried));
        jdbc.sql("UPDATE review SET requested_by_id=:other WHERE id=:review")
                .param("other", data.member(workspace(scenario)).getId())
                .param("review", trial.review().getId())
                .update();

        notFound(step(other, own));
        notFound(steps(foreign));
        notFound(step(foreign, succeeded(foreign, "read")));
        notFound(steps(trial));
        notFound(step(trial, tried));
    }

    @Test
    void shouldRefuseAMemberAndAnInstanceAdminWithoutAnOwnAdminMembership() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var read = succeeded(review, "read");
        var member = data.member(workspace(scenario)).getId();

        linkFailure(review);
        for (String token : List.of("mock-jwt-member-" + member, "mock-jwt-admin-" + member)) {
            admin = token;
            get(steps(review)).expectStatus().isForbidden().expectBody(Void.class);
            get(step(review, read)).expectStatus().isForbidden().expectBody(Void.class);
        }
        assertThat(failures(review).isMissingNode()).isTrue();
    }

    private ReviewAdmissionData.Pending about(Scenario of, ReviewAudience audience) {
        var review = admissions.about(of, of.account().getId(), audience);
        ReviewStepFixtures.copied(workspace(of), review.jobId(), "[]", "[]");
        return review;
    }

    private static UUID succeeded(ReviewAdmissionData.Pending review, String path) {
        return store(
                review,
                path,
                ReviewStepView.State.SUCCEEDED,
                "{\"label\":\"Read the work\",\"answer\":{\"quote\":\"%s\"}}".formatted(WORDS));
    }

    private static UUID store(
            ReviewAdmissionData.Pending review, String path, ReviewStepView.State status, @Nullable String content) {
        return ReviewStepFixtures.store(workspace(review.scenario()), review.jobId(), path, status, content);
    }

    private static long workspace(Scenario of) {
        return Objects.requireNonNull(of.workspace().getId());
    }

    private static String row(JsonNode step) {
        return String.join(
                " ",
                step.path("id").asString(),
                step.path("state").asString(),
                step.path("failureReason").asString("null"),
                step.path("contentState").asString());
    }

    private static void assertNoContents(JsonNode one) {
        for (String field : List.of("label", "answer", "failure"))
            assertThat(one.path(field).isNull()).as(field).isTrue();
        assertThat(one.toString()).doesNotContain(WORDS);
    }

    private String steps(ReviewAdmissionData.Pending review) {
        return steps(review.review().getId());
    }

    private String ownSteps(ReviewAdmissionData.Pending review) {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/my-reviews/"
                + review.review().getId() + "/calls?itemId="
                + review.scenario().item().getId();
    }

    private String steps(UUID review) {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/" + review + "/calls";
    }

    private String step(ReviewAdmissionData.Pending review, UUID id) {
        return steps(review) + "/" + id;
    }

    private WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(admin))
                .exchange();
    }

    private void notFound(String path) {
        get(path).expectStatus().isNotFound().expectBody(Void.class);
    }

    private JsonNode ok(String path) {
        return json.readTree(Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }
}
