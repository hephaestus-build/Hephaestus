package de.tum.cit.aet.hephaestus.reviews.trace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What staff and the reviewed person read of the steps of a review, on work that Hephaestus may really read. */
class ReviewStepsReadIntegrationTest extends BaseIntegrationTest {
    private static final String WORDS = "SENTINEL_WORDS_OF_THE_WORK";
    private static final String DIGEST = "a".repeat(32);
    private static final String ROUND = "check[" + DIGEST + "]";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData pulls;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private ResultRepository results;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private WorkflowVersionService packages;

    @Autowired
    private PracticeWorkflows workflows;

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
    void shouldListEachStepWithoutItsContentsAndGiveTheContentsOfOne() {
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        var read = succeeded(review, ROUND);
        var failed = store(
                review,
                ROUND + "/judge",
                ReviewStepStatus.FAILED,
                "{\"error\":\"The model said: %s\"}".formatted(WORDS));
        var open = store(review, ROUND + "/explain", ReviewStepStatus.RUNNING, null);
        var old = store(review, "combine", ReviewStepStatus.SUCCEEDED, null);
        var stopped = store(review, "report", ReviewStepStatus.RUNNING, null);
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE review_step SET job_attempt=job_attempt+1 WHERE id=?", stopped);

        var list = ok(steps(review));

        assertThat(list.path("contentState").asString()).isEqualTo("SHOWN");
        assertThat(list.path("steps").valueStream().map(ReviewStepsReadIntegrationTest::row))
                .containsExactly(
                        read + " check[1] SUCCEEDED null STORED",
                        failed + " check[1]/judge FAILED MODEL_FAILED STORED",
                        open + " check[1]/explain RUNNING null NONE",
                        old + " combine SUCCEEDED null EXPIRED",
                        stopped + " report INTERRUPTED null NONE");
        assertThat(list.path("steps")
                        .valueStream()
                        .map(step -> step.path("endedAt").isNull()))
                .as("a running step has no end, and nobody knows the end of an interrupted one")
                .containsExactly(false, false, true, false, true);
        assertThat(list.path("steps").path(1).path("parentPath").asString()).isEqualTo("check[1]");
        assertThat(list.toString()).doesNotContain(WORDS, DIGEST);

        var one = ok(step(review, read));
        assertThat(one.toString()).doesNotContain(DIGEST);
        assertThat(one.path("step")).isEqualTo(list.path("steps").path(0));
        assertThat(one.path("loopKey").asString()).isEqualTo("src/" + WORDS);
        assertThat(one.path("output")).isEqualTo(json.readTree("{\"quote\":\"%s\"}".formatted(WORDS)));
        assertThat(ok(step(review, failed)).path("error").asString()).isEqualTo("The model said: " + WORDS);
        assertThat(ok(step(review, old)).path("output").isNull()).isTrue();
    }

    @Test
    void shouldNameThePracticeThatAStepChecksAlsoOnceItsContentsAreGone() {
        long workspace = workspace(scenario);
        long hand = packages.save(workspace, "hand-off", packageOfTwo(), null);
        var issue = scenario.practice();
        var verify = versions.create(new PracticeVersionService.NewPractice(
                workspace, "verifies", scenario.item().getKind(), DefinitionTestFixtures.definition(), null, 0, null));
        long namesIssue = named(issue, "Name the issue", hand, "names-issue");
        long verifies = named(verify, "Say how to verify", hand, "verify");
        var again = versions.create(new PracticeVersionService.NewPractice(
                workspace, "again", scenario.item().getKind(), DefinitionTestFixtures.definition(), null, 0, null));
        long namesIssueToo = named(again, "Name the issue again", hand, "names-issue");
        var workflow = Objects.requireNonNull(
                        workflows.pinned(workspace, Set.of(verifies)).get(verifies))
                .workflow();
        var review = about(scenario, ReviewAudience.OPERATIONAL);
        pin(review, issue, namesIssue);
        addTo(review, verify, verifies);
        addTo(review, again, namesIssueToo);
        var both = new WorkflowInvocation(workflow.id(), List.of(id(issue), id(verify)));
        var alone = new WorkflowInvocation(workflow.id(), List.of(id(again)));
        runs(review, both, alone);
        String first = ReviewStepFixtures.root(workflow, both) + "/";
        String second = ReviewStepFixtures.root(workflow, alone) + "/";
        String withKey = "{\"key\":\"src/File.java\",\"output\":1}";
        store(review, first + round("check", "names-issue"), ReviewStepStatus.SUCCEEDED, null);
        store(review, first + round("check", "verify"), ReviewStepStatus.SUCCEEDED, withKey);
        store(review, first + round("check", "src/File.java"), ReviewStepStatus.SUCCEEDED, withKey);
        store(review, second + round("check", "names-issue"), ReviewStepStatus.SUCCEEDED, null);
        store(review, second + round("check", "verify"), ReviewStepStatus.SUCCEEDED, null);

        var list = ok(steps(review)).path("steps");

        assertThat(list.valueStream().map(ReviewStepsReadIntegrationTest::practice))
                .containsExactly(
                        "hand-off[1]/check[2] EXPIRED " + issue.getSlug() + " Name the issue",
                        "hand-off[1]/check[3] STORED verifies Say how to verify",
                        "hand-off[1]/check[4] STORED null null",
                        "hand-off[5]/check[2] EXPIRED again Name the issue again",
                        "hand-off[5]/check[3] EXPIRED null null");
        String one = steps(review) + "/" + list.path(0).path("id").asString();
        assertThat(ok(one).path("step")).isEqualTo(list.path(0));
    }

    @Test
    void shouldShowNobodyTheStepsOfAPersonalReview() {
        var review = about(scenario, ReviewAudience.PERSONAL);
        var read = succeeded(review, ROUND);

        assertThat(ok(steps(review)).path("contentState").asString()).isEqualTo("HIDDEN");
        assertThat(ok(steps(review)).path("steps").isEmpty()).isTrue();
        notFound(step(review, read));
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
    void shouldShowThePersonOnlyTheStepsOfThePracticesThatTheirPageShows() {
        long workspace = workspace(scenario);
        long hand = packages.save(workspace, "hand-off", packageOfTwo(), null);
        var issue = scenario.practice();
        var verify = versions.create(new PracticeVersionService.NewPractice(
                workspace, "verifies", scenario.item().getKind(), DefinitionTestFixtures.definition(), null, 0, null));
        long namesIssue = named(issue, "Name the issue", hand, "names-issue");
        long verifies = named(verify, "Say how to verify", hand, "verify");
        var workflow = Objects.requireNonNull(
                        workflows.pinned(workspace, Set.of(verifies)).get(verifies))
                .workflow();
        var review = about(scenario, ReviewAudience.PERSONAL);
        admissions.assigned(review, verify);
        pin(review, issue, namesIssue);
        pin(review, verify, verifies);
        var both = new WorkflowInvocation(workflow.id(), List.of(id(issue), id(verify)));
        runs(review, both);
        String run = ReviewStepFixtures.root(workflow, both);
        String error = "{\"error\":\"%s\"}".formatted(WORDS);
        store(review, run, ReviewStepStatus.FAILED, error);
        succeeded(review, run + "/read");
        store(review, run + "/" + round("check", "names-issue"), ReviewStepStatus.FAILED, error);
        succeeded(review, run + "/" + round("check", "verify"));
        succeeded(review, run + "/" + round("check", "verify") + "/judge");
        succeeded(review, "of-no-known-run");

        var list = ok(ownSteps(review));

        assertThat(list.path("steps").valueStream().map(ReviewStepsReadIntegrationTest::practice))
                .containsExactly(
                        "hand-off[1] UNAVAILABLE null null",
                        "hand-off[1]/read UNAVAILABLE null null",
                        "hand-off[1]/check[2] UNAVAILABLE " + issue.getSlug() + " Name the issue",
                        "hand-off[1]/check[3] UNAVAILABLE verifies Say how to verify",
                        "hand-off[1]/check[3]/judge UNAVAILABLE null null");
        assertThat(list.path("steps").path(2).path("reason").asString()).isEqualTo("MODEL_FAILED");
        assertThat(list.path("steps").path(2).path("parentPath").asString()).isEqualTo("hand-off[1]");
        assertThat(list.path("steps").path(2).path("label").asString())
                .as("the words of the package for the step")
                .isEqualTo("Checking");
        assertThat(list.path("steps").path(0).path("label").isNull()).isTrue();
        assertThat(list.toString()).doesNotContain(WORDS);
        assertThat(ok(steps(review)).path("contentState").asString())
                .as("the person is an admin, and the route for staff shows them no more than other staff")
                .isEqualTo("HIDDEN");

        feedbackOff(issue);
        list = ok(ownSteps(review));
        assertThat(list.path("steps").valueStream().map(ReviewStepsReadIntegrationTest::practice))
                .as("no step, name or gap in the numbers of a practice in feedback mode Off, and no shared step")
                .containsExactly(
                        "hand-off[1]/check[2] UNAVAILABLE verifies Say how to verify",
                        "hand-off[1]/check[2]/judge UNAVAILABLE null null");
        assertThat(list.toString())
                .as("the run failed only because of the hidden practice")
                .doesNotContain("FAILED");
        assertThat(list.path("steps").path(0).path("parentPath").isNull()).isTrue();
        assertThat(list.path("steps").path(1).path("parentPath").asString()).isEqualTo("hand-off[1]/check[2]");
        feedbackOff(verify);
        notFound(ownSteps(review));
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
        var read = succeeded(review, ROUND);
        var failed =
                store(review, "judge", ReviewStepStatus.FAILED, "{\"error\":\"The model said: %s\"}".formatted(WORDS));
        assertThat(ok(step(review, read)).toString()).contains(WORDS);
        assertThat(ok(step(review, failed)).toString()).contains(WORDS);

        jdbc.sql("DELETE FROM repository_to_monitor WHERE workspace_id=:workspace")
                .param("workspace", scenario.workspace().getId())
                .update();

        assertThat(row(ok(steps(review)).path("steps").path(0)))
                .isEqualTo(read + " check[1] SUCCEEDED null UNAVAILABLE");
        assertThat(ok(steps(review)) + ok(step(review, read)).toString()).doesNotContain(DIGEST);
        assertNoContents(ok(step(review, read)));
        assertNoContents(ok(step(review, failed)));
    }

    @Test
    void shouldKeepTheContentsOfOnlyTheJobWhoseCopyNamesACoAuthorWithoutAi() {
        var result = data.operationalResult(scenario, ResultOutcome.MET, Instant.now());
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
        var alone = data.job(result);
        ReviewStepFixtures.copied(workspace(scenario), alone, "[]", "[]");
        var together = data.job(result);
        ReviewStepFixtures.copied(workspace(scenario), together, """
                [{"providerType":"GITHUB","providerOrigin":"https://github.com","subject":"%s","madeChange":true}]
                """.formatted(identity.getProviderUserKey()), "[]");
        String content = "{\"output\":\"%s\"}".formatted(WORDS);
        var first = ReviewStepFixtures.store(workspace(scenario), alone, "read", ReviewStepStatus.SUCCEEDED, content);
        var second =
                ReviewStepFixtures.store(workspace(scenario), together, "read", ReviewStepStatus.SUCCEEDED, content);
        String steps = steps(result.getReviewId());
        assertThat(ok(steps).path("steps").valueStream().map(ReviewStepsReadIntegrationTest::row))
                .containsExactly(first + " read SUCCEEDED null STORED", second + " read SUCCEEDED null STORED");

        jdbc.sql("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=:id")
                .param("id", coAuthor.getId())
                .update();

        assertThat(ok(steps).path("steps").valueStream().map(ReviewStepsReadIntegrationTest::row))
                .containsExactly(first + " read SUCCEEDED null STORED", second + " read SUCCEEDED null UNAVAILABLE");
        assertThat(ok(steps + "/" + first).toString()).contains(WORDS);
        assertNoContents(ok(steps + "/" + second));
    }

    @Test
    void shouldShowNoStepsOnceTheSubmittedVersionEnded() {
        scenario = data.scenario();
        admin = ReviewIntegrationData.memberToken(scenario);
        var course = scenario.workspace();
        teams.teamMentoring(course, true);
        long reader = Objects.requireNonNull(scenario.account().getId());
        UUID team = teams.team(course, reader);
        long board = teams.teamItem(course, team, "team.board");
        UUID version = teams.version(course, board, reader);
        UUID id = teams.result(
                scenario,
                "TEAM",
                team,
                "SUBMITTED_VERSION",
                teams.item(course, "team.board", board),
                version.toString(),
                null);
        var result = results.findByIdAndWorkspaceId(id, workspace(scenario)).orElseThrow();
        var read = ReviewStepFixtures.store(
                workspace(scenario), data.job(result), "read", ReviewStepStatus.SUCCEEDED, null);
        String steps = steps(result.getReviewId());
        assertThat(ok(steps).path("contentState").asString()).isEqualTo("SHOWN");
        assertThat(ok(steps).path("steps").size()).isEqualTo(1);
        ok(steps + "/" + read);

        jdbc.sql("UPDATE team_item_version SET state='WITHDRAWN',title=NULL WHERE id=:id")
                .param("id", version)
                .update();

        assertThat(ok(steps).path("contentState").asString()).isEqualTo("UNAVAILABLE");
        assertThat(ok(steps).path("steps").isEmpty()).isTrue();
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

        for (String token : List.of("mock-jwt-member-" + member, "mock-jwt-admin-" + member)) {
            admin = token;
            get(steps(review)).expectStatus().isForbidden().expectBody(Void.class);
            get(step(review, read)).expectStatus().isForbidden().expectBody(Void.class);
        }
    }

    private ReviewAdmissionData.Pending about(Scenario of, ReviewAudience audience) {
        var review = admissions.about(of, of.account().getId(), audience);
        ReviewStepFixtures.copied(workspace(of), review.jobId(), "[]", "[]");
        return review;
    }

    private long named(Practice practice, String name, long workflow, String key) {
        var definition = DefinitionTestFixtures.definition(name, "Explain the change and its purpose.");
        return Objects.requireNonNull(
                versions.appendWithWorkflow(practice, definition, new WorkflowPin(workflow, key), null)
                        .getId());
    }

    private static void pin(ReviewAdmissionData.Pending review, Practice practice, long version) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_practice SET practice_version_id=? WHERE review_id=? AND practice_id=?",
                        version,
                        review.review().getId(),
                        practice.getId());
    }

    private static void addTo(ReviewAdmissionData.Pending review, Practice practice, long version) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('practice_id',CAST(? AS bigint),'practice_version_id',CAST(? AS bigint)))).*
                FROM review_practice p WHERE p.review_id=? AND p.practice_id=?
                """,
                        practice.getId(),
                        version,
                        review.review().getId(),
                        review.scenario().practice().getId());
    }

    private void runs(ReviewAdmissionData.Pending review, WorkflowInvocation... runs) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review SET checks=jsonb_set(checks,'{invocations}',CAST(? AS jsonb)) WHERE id=?",
                        json.writeValueAsString(List.of(runs)),
                        review.review().getId());
    }

    private static long id(Practice practice) {
        return Objects.requireNonNull(practice.getId());
    }

    /** The path as the runner builds it from the loop key. */
    private static String round(String name, String loopKey) {
        return name + "[" + CanonicalDigest.sha256Hex(loopKey).substring(0, 32) + "]";
    }

    private static String practice(JsonNode step) {
        return String.join(
                " ",
                step.path("path").asString(),
                step.path("contents").asString(),
                step.path("practice").path("slug").asString("null"),
                step.path("practice").path("name").asString("null"));
    }

    private static Map<String, String> packageOfTwo() {
        String part = """
                {"itemKind":"scm.pull_request","modelPurposes":["check"]}""";
        return Map.of("workflow.json", """
                {"format":"hephaestus.workflow/1","name":"Hand-off","runsTogether":true,
                  "steps":[{"name":"check","kind":"AGENT","label":"Checking"}],"practices":{"names-issue":%s,"verify":%s}}
                """.formatted(part, part), "workflow.ts", "export {};\n");
    }

    private static UUID succeeded(ReviewAdmissionData.Pending review, String path) {
        return store(
                review,
                path,
                ReviewStepStatus.SUCCEEDED,
                "{\"key\":\"src/%s\",\"output\":{\"quote\":\"%s\"}}".formatted(WORDS, WORDS));
    }

    private static UUID store(
            ReviewAdmissionData.Pending review, String path, ReviewStepStatus status, @Nullable String content) {
        return ReviewStepFixtures.store(workspace(review.scenario()), review.jobId(), path, status, content);
    }

    private static long workspace(Scenario of) {
        return Objects.requireNonNull(of.workspace().getId());
    }

    private static String row(JsonNode step) {
        return String.join(
                " ",
                step.path("id").asString(),
                step.path("path").asString(),
                step.path("state").asString(),
                step.path("reason").asString("null"),
                step.path("contents").asString());
    }

    private static void assertNoContents(JsonNode one) {
        for (String field : List.of("loopKey", "output", "error"))
            assertThat(one.path(field).isNull()).as(field).isTrue();
        assertThat(one.toString()).doesNotContain(WORDS);
    }

    private String steps(ReviewAdmissionData.Pending review) {
        return steps(review.review().getId());
    }

    private String ownSteps(ReviewAdmissionData.Pending review) {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/my-reviews/"
                + review.review().getId() + "/steps?itemId="
                + review.scenario().item().getId();
    }

    private void feedbackOff(Practice practice) {
        jdbc.sql("UPDATE practice SET feedback_mode='OFF' WHERE id=:id")
                .param("id", practice.getId())
                .update();
    }

    private String steps(UUID review) {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/" + review + "/steps";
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
