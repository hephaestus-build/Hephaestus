package de.tum.cit.aet.hephaestus.reviews.history;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.testconfig.AnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://docs.example.test"
        })
class MyReviewsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    MonitoredPullRequestData monitored;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    JdbcClient rows;

    @Autowired
    OwnerScope owners;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    OpenWork openWork;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        reviews = fixtureSql.asWorkspaceCaller(reviews);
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

    private void openToMembers() {
        assertThat(fixtureRows.update(
                        """
                UPDATE github.connected_repository SET visibility_class='WORKSPACE',proof_state='PROVEN',
                    proof_reason='PUBLIC_ON_PROVIDER',repository_visibility_confirmed_at=statement_timestamp(),
                    public_observation_at=statement_timestamp(),%s WHERE workspace_id=?
                """.formatted(WITH_CURRENT_ACCESS), scenario.workspace().getId()))
                .isPositive();
    }

    private void closeToMembers() {
        assertThat(fixtureRows.update("""
                UPDATE github.connected_repository SET visibility_class='RESTRICTED',proof_state='PENDING',
                    proof_reason='LISTING_INCOMPLETE',repository_visibility_confirmed_at=NULL,public_observation_at=NULL
                WHERE workspace_id=?
                """, scenario.workspace().getId())).isPositive();
    }

    @Test
    void shouldShowOnlyTheReadersAnswerDuringAndAfterTheReviewWhileTheWorkIsOpen() {
        scenario = monitored.of(scenario);
        openToMembers();
        long workspace = scenario.workspace().getId();
        long reader = Objects.requireNonNull(scenario.account().getId());
        long other = Objects.requireNonNull(data.member(workspace).getId());
        var now = Instant.now();
        var review = data.activeReview(scenario, reader, ReviewStatus.RUNNING, now, null);
        var mine = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            data.freeze(workspace, review.getId(), other, AboutRole.AUTHOR);
            for (long author : List.of(reader, other)) {
                AnswerRows.store(
                        rows,
                        workspace,
                        review.getId(),
                        review.getItemId(),
                        Objects.requireNonNull(review.getItemVersion()),
                        new AnswerRows.Said(
                                author == reader ? mine : UUID.randomUUID(),
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                List.of(author)),
                        "comment",
                        "1",
                        "The comment does not name a task.",
                        now);
            }
        });
        String path = "/reviews/items/" + review.getItemId() + "/checks";
        onlyAnswer(path, mine);
        review.setAdmittedAt(now);
        review.end(ReviewStatus.COMPLETE, null, now);
        reviews.saveAndFlush(review);
        onlyAnswer(path, mine);
        closeToMembers();
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(0);
        openToMembers();
        onlyAnswer(path, mine);
    }

    private void onlyAnswer(String path, UUID id) {
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(id.toString());
    }

    @Test
    void shouldPageTheSamePersonsWorkInOnlyTheRequestedWorkspace() {
        scenario = monitored.of(scenario);
        openToMembers();
        var other = data.inAnotherWorkspace(scenario);
        fixtureRows.update(
                "INSERT INTO membership(workspace_id,account_id) VALUES(?,?)",
                other.workspace().getId(),
                scenario.account().getId());
        var account = Objects.requireNonNull(scenario.account().getId());
        var now = Instant.now();
        data.activeReview(other, account, ReviewStatus.RUNNING, now, account);
        var older = data.activeReview(scenario, account, ReviewStatus.QUEUED, now.minusSeconds(30), null);
        var newer = data.activeReview(
                monitored.another(scenario), account, ReviewStatus.RUNNING, now.minusSeconds(10), null);
        var cursor = new AtomicReference<String>();
        get("/my-reviews?size=1")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].reviewId")
                .isEqualTo(newer.getId().toString())
                .jsonPath("$.content[0].status")
                .isEqualTo("RUNNING")
                .jsonPath("$.content[0].itemId")
                .isEqualTo(Long.toString(newer.getItemId()))
                .jsonPath("$.nextCursor")
                .value(String.class, cursor::set);
        get("/my-reviews?size=1&cursor=" + cursor.get())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].reviewId")
                .isEqualTo(older.getId().toString())
                .jsonPath("$.nextCursor")
                .doesNotExist();
    }

    @Test
    void shouldOmitTrialsAndBoardReviewsEvenForTheNamedMember() {
        long account = Objects.requireNonNull(scenario.account().getId());
        var trial = data.activeReview(
                scenario,
                account,
                ReviewStatus.QUEUED,
                Instant.now(),
                account,
                ReviewKind.TRIAL,
                ReviewVersionKind.ITEM_REVISION);
        var board = data.onOtherWork(
                scenario,
                new ItemKind("figma.board"),
                BoardRows.board(scenario.workspace().getId()));
        var boardReview = data.activeReview(
                board,
                account,
                ReviewStatus.QUEUED,
                Instant.now(),
                account,
                ReviewKind.ITEM,
                ReviewVersionKind.SUBMITTED_VERSION,
                ReviewAudience.BOARD);
        get("/my-reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(0);
        for (var review : List.of(trial, boardReview)) {
            get("/evaluation/traces/items/" + review.getItemId() + "/mine?reviewId=" + review.getId())
                    .expectStatus()
                    .isNotFound();
        }
    }

    @Test
    void shouldLetOnlyTheAuthorStopOrRepeatTheirReview() {
        // The author can open a seeded document. A seeded pull request has no repository, so nobody can open it.
        scenario = data.scenario(new ItemKind("outline.document"));
        long workspace = scenario.workspace().getId();
        var author = data.member(workspace);
        UUID review = data.activeReview(
                        scenario, Objects.requireNonNull(author.getId()), ReviewStatus.RUNNING, Instant.now(), null)
                .getId();
        UUID run = run(review, false);
        UUID ended = run(review, true);
        // The owner of the workspace has the rights of an admin.
        for (var other : List.of(data.member(workspace), scenario.account())) {
            assertThat(refusal(other, POST, run, "stop")).isEqualTo(refusal(other, POST, UUID.randomUUID(), "stop"));
            assertThat(refusal(other, POST, ended, "again"))
                    .isEqualTo(refusal(other, POST, UUID.randomUUID(), "again"));
        }
        assertThat(reviews.findByIdAndWorkspaceId(review, workspace).orElseThrow())
                .satisfies(kept -> assertThat(kept.getStatus()).isEqualTo(ReviewStatus.RUNNING))
                .satisfies(kept -> assertThat(kept.isCancelRequested()).isFalse());
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM review WHERE workspace_id=?", Long.class, workspace))
                .isEqualTo(1);

        // A run that still goes cannot be repeated.
        assertThat(refusal(author, POST, run, "again")).isEqualTo(refusal(author, POST, UUID.randomUUID(), "again"));
        // The author passes the check of the run. The seeded document is not stored at a tool, so the request can end
        // later.
        assertThat(ask(author, POST, ended, "again")
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .isNotNull()
                .doesNotContain("find that run");
        ask(author, POST, run, "stop").expectStatus().is2xxSuccessful();
        assertThat(reviews.findByIdAndWorkspaceId(review, workspace).orElseThrow())
                .matches(stopped -> stopped.isCancelRequested() || stopped.getStatus() == ReviewStatus.CANCELLED);
    }

    /** One address answers the person whose work the run is about, and an admin about a review for admins. */
    @Test
    void shouldReadARunOnlyForTheReadersOfItsReview() {
        // The tool opens the work for each of them, so only the run can refuse.
        doReturn(true)
                .when(AopTestUtils.<OpenWork>getUltimateTargetObject(openWork))
                .opens(anyLong(), any(), anyLong());
        scenario = data.scenario(new ItemKind("outline.document"));
        var author = data.member(scenario.workspace().getId());
        long subject = Objects.requireNonNull(author.getId());
        var admin = scenario.account();
        var member = data.member(scenario.workspace().getId());
        UUID personal = run(
                data.activeReview(scenario, subject, ReviewStatus.RUNNING, Instant.now(), null)
                        .getId(),
                false);
        UUID operational = run(
                data.activeReview(
                                scenario,
                                subject,
                                ReviewStatus.RUNNING,
                                Instant.now(),
                                null,
                                ReviewKind.ITEM,
                                ReviewVersionKind.ITEM_REVISION,
                                ReviewAudience.OPERATIONAL)
                        .getId(),
                false);
        String step = "steps/" + "a".repeat(64);

        for (String read : List.of("page", step)) {
            ask(author, GET, personal, read).expectStatus().isOk();
            ask(admin, GET, operational, read).expectStatus().isOk();
        }
        ask(author, GET, personal, "page").expectBody().jsonPath("$.canStop").isEqualTo(true);
        ask(admin, GET, operational, "page").expectBody().jsonPath("$.canStop").isEqualTo(false);

        for (String read : List.of("page", "events", step, "live")) {
            for (var other : List.of(admin, member)) refusedLikeAnUnknownRun(other, personal, read);
            for (var other : List.of(author, member)) refusedLikeAnUnknownRun(other, operational, read);
        }
        // An admin reads the run, and only the person whose work it is changes it.
        for (String change : List.of("stop", "again"))
            assertThat(refusal(admin, POST, operational, change))
                    .isEqualTo(refusal(admin, POST, UUID.randomUUID(), change));

        // The same persons ask in another workspace of theirs.
        scenario = data.inAnotherWorkspace(scenario);
        for (var person : List.of(author, admin))
            fixtureRows.update(
                    "INSERT INTO membership(workspace_id,account_id,role,role_source) VALUES(?,?,'ADMIN','PERSON')",
                    scenario.workspace().getId(),
                    person.getId());
        for (String read : List.of("page", "events", step, "live")) {
            refusedLikeAnUnknownRun(author, personal, read);
            refusedLikeAnUnknownRun(admin, operational, read);
        }
    }

    private void refusedLikeAnUnknownRun(Account account, UUID run, String read) {
        assertThat(refusal(account, GET, run, read)).isEqualTo(refusal(account, GET, UUID.randomUUID(), read));
    }

    private UUID run(UUID review, boolean ended) {
        long workspace = scenario.workspace().getId();
        var run = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            fixtureRows.update("""
                INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,queued_at,
                    ended_at,last_position)
                VALUES (?,?,?,'{"workflow":"clear-words"}','[]',now(),CASE WHEN ? THEN now() END,0)
                """, workspace, review, run, ended);
        });
        return run;
    }

    private WebTestClient.ResponseSpec ask(Account account, HttpMethod method, UUID run, String what) {
        return http.method(method)
                .uri(root() + "/runs/" + run + "/" + what)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account.getId()))
                .exchange();
    }

    /** The words of the 404, without what names the request itself. */
    private Map<String, Object> refusal(Account account, HttpMethod method, UUID run, String what) {
        var body = new HashMap<>(Objects.requireNonNull(ask(account, method, run, what)
                .expectStatus()
                .isNotFound()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody()));
        assertThat(body).containsKey("detail");
        body.remove("requestId");
        return body;
    }

    @Test
    void shouldLimitAnEmptyReceiptTraceToItsRequestedItem() {
        var review = data.requestedReview(
                scenario,
                ReviewStatus.QUEUED,
                Objects.requireNonNull(scenario.account().getId()));
        var other = data.onWorkUnder(scenario, scenario.item().getId(), 42L);
        get("/evaluation/traces/items/" + other.item().getId() + "/mine?reviewId=" + review.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        get("/evaluation/traces/items/" + scenario.item().getId() + "/mine?reviewId=" + review.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.review.id")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.review.status")
                .isEqualTo("QUEUED")
                .jsonPath("$.checks")
                .doesNotExist()
                .jsonPath("$.live")
                .isEmpty()
                .jsonPath("$.events.length()")
                .isEqualTo(0);
    }

    /** A listed review still opens when the reader loses access to the evidence. */
    @Test
    void shouldOpenAListedReviewThatTheReaderDidNotRequestWhenItsEvidenceIsHidden() {
        scenario = monitored.of(scenario);
        openToMembers();
        var review = data.answered(scenario, Instant.now().minus(120, ChronoUnit.DAYS), ReviewAudience.PERSONAL);
        review.setOrigin(ReviewOrigin.EVENT);
        review.setRequestedById(null);
        reviews.saveAndFlush(review);
        var path = "/evaluation/traces/items/" + scenario.item().getId() + "/mine?reviewId=" + review.getId();
        get("/my-reviews?size=1")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].reviewId")
                .isEqualTo(review.getId().toString());
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.review.id")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.item.reference.availability")
                .isEqualTo("AVAILABLE");
        closeToMembers();
        get("/my-reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].reviewId")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.content[0].reference.availability")
                .isEqualTo("UNAVAILABLE");
        for (String endpoint : List.of(path, "/evaluation/traces/mine/" + review.getId())) {
            get(endpoint)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.review.id")
                    .isEqualTo(review.getId().toString())
                    .jsonPath("$.item.reference.availability")
                    .isEqualTo("UNAVAILABLE")
                    .jsonPath("$.review.itemVersion")
                    .doesNotExist()
                    .jsonPath("$.checks")
                    .doesNotExist()
                    .jsonPath("$.events.length()")
                    .isEqualTo(0)
                    .jsonPath("$.runs.length()")
                    .isEqualTo(0);
        }
    }

    @Test
    void foreignReviewIsNotFound() {
        var r = data.answered(data.scenario(), Instant.now(), ReviewAudience.PERSONAL);
        get("/evaluation/traces/mine/" + r.getId()).expectStatus().isNotFound().expectBody(Void.class);
    }
}
