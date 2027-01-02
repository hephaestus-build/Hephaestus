package de.tum.cit.aet.hephaestus.reviews.checks.history;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class PracticeProfileReviewIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @MockitoBean
    EvidenceAuthorization evidenceAuthorization;

    @BeforeEach
    void permitStoredEvidence() {
        Mockito.when(evidenceAuthorization.permitsAll(
                        ArgumentMatchers.anyLong(), ArgumentMatchers.anyCollection(), ArgumentMatchers.any()))
                .thenAnswer(i -> {
                    long ws = i.getArgument(0);
                    Collection<CheckFacts> rows = i.getArgument(1);
                    return rows.stream()
                            .filter(r -> r.workspaceId() == ws)
                            .map(CheckFacts::id)
                            .collect(Collectors.toSet());
                });
    }

    @Autowired
    ItemRepository items;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    OwnerScope owners;

    @Autowired
    TransactionTemplate transactions;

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

    @Test
    void shouldListOnlyOwnDirectReviewChildrenWithTheirParentPullRequest() {
        var at = Instant.now();
        var parentCheck = data.check(scenario, CheckOutcome.MET, at);
        var first = historyItem(scenario.account(), "github.pull_request_review", scenario.item());
        var firstCheck = data.check(first, CheckOutcome.NOT_MET, at.plusSeconds(1));
        var second = historyItem(scenario.account(), "github.pull_request_review", scenario.item());
        var secondCheck = data.check(second, CheckOutcome.MET, at.plusSeconds(2));
        var anotherDeveloper =
                historyItem(data.member(scenario.workspace().getId()), "github.pull_request_review", scenario.item());
        data.check(anotherDeveloper, CheckOutcome.NOT_MET, at.plusSeconds(3));
        var otherParent = historyItem(scenario.account(), "github.pull_request", scenario.item());
        data.check(
                historyItem(scenario.account(), "github.pull_request_review", otherParent.item()),
                CheckOutcome.NOT_MET,
                at.plusSeconds(5));
        data.check(data.scenario(), CheckOutcome.NOT_MET, at.plusSeconds(6));
        WorkFixtures.withdraw(
                scenario.workspace().getId(),
                Objects.requireNonNull(scenario.item().getActingConnectionId()),
                scenario.item().getId());

        get("/practices/items/" + scenario.item().getId() + "/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(3)
                .jsonPath("$.content[*].review.id")
                .value(ids -> assertThat(ids)
                        .asInstanceOf(InstanceOfAssertFactories.list(String.class))
                        .containsExactlyInAnyOrder(
                                parentCheck.getReviewId().toString(),
                                firstCheck.getReviewId().toString(),
                                secondCheck.getReviewId().toString()));
        get("/practices/items/" + first.item().getId() + "/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].review.id")
                .isEqualTo(firstCheck.getReviewId().toString());
    }

    @Test
    void shouldKeepReviewChildEvidenceHiddenInParentHistoryWhenNotAuthorized() {
        var child = historyItem(scenario.account(), "github.pull_request_review", scenario.item());
        var check = data.check(child, CheckOutcome.NOT_MET, Instant.now());
        Mockito.when(evidenceAuthorization.permitsAll(
                        ArgumentMatchers.anyLong(), ArgumentMatchers.anyCollection(), ArgumentMatchers.any()))
                .thenReturn(Set.of());
        get("/practices/items/" + scenario.item().getId() + "/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].review.id")
                .isEqualTo(check.getReviewId().toString())
                .jsonPath("$.content[0].checks[0].summary")
                .doesNotExist()
                .jsonPath("$.content[0].checks[0].problems.length()")
                .isEqualTo(0);
    }

    private Scenario historyItem(Account account, String kind, Item parent) {
        var ref = WorkFixtures.supply(
                parent.getWorkspaceId(),
                Objects.requireNonNull(parent.getActingConnectionId()),
                new ItemKind(kind),
                UUID.randomUUID().toString(),
                parent.getId());
        var item = items.findByIdAndWorkspaceId(ref.itemId(), ref.workspaceId()).orElseThrow();
        var definition = DefinitionTestFixtures.definition(
                item.getKind(), "Historical readback", "Check the captured work.", null);
        if (kind.equals("github.pull_request_review")) {
            definition = DefinitionTestFixtures.withAbout(
                    DefinitionTestFixtures.withReviewOn(definition, new ReviewOn(List.of("submitted"), Map.of())),
                    AboutRole.REVIEWER);
        }
        var practice = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "history-" + UUID.randomUUID(),
                PracticeKind.of(item.getKind()),
                definition,
                null,
                0,
                account.getId()));
        return new Scenario(scenario.workspace(), account, practice, item);
    }

    @Test
    void shouldShowOnlyTheReadersCheckDuringAndAfterTheReviewUntilOff() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now(), ReviewStatus.RUNNING);
        var other = data.member(scenario.workspace().getId());
        fixtureRows.update("""
            INSERT INTO review_check SELECT (jsonb_populate_record(r,
                jsonb_build_object('id',gen_random_uuid(),'about_account_id',?::bigint))).*
            FROM review_check r WHERE id=?
            """, other.getId(), check.getId());
        var path = "/evaluation/traces/items/" + scenario.item().getId() + "/mine?reviewId=" + check.getReviewId();
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.checks.length()")
                .isEqualTo(1)
                .jsonPath("$.checks[0].id")
                .isEqualTo(check.getId().toString());
        fixtureRows.update("UPDATE review SET status='COMPLETE',completed_at=now() WHERE id=?", check.getReviewId());
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.checks.length()")
                .isEqualTo(1)
                .jsonPath("$.checks[0].id")
                .isEqualTo(check.getId().toString());
        fixtureRows.update(
                "UPDATE practice SET feedback_mode='OFF' WHERE id=?",
                scenario.practice().getId());
        get(path).expectStatus().isNotFound();
        get("/my-reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(0);
    }

    @Test
    void shouldPageTheSamePersonsWorkInOnlyTheRequestedWorkspace() {
        var other = data.inAnotherWorkspace(scenario);
        fixtureRows.update(
                "INSERT INTO membership(workspace_id,account_id) VALUES(?,?)",
                other.workspace().getId(),
                scenario.account().getId());
        var account = Objects.requireNonNull(scenario.account().getId());
        var now = Instant.now();
        data.activeReview(other, account, ReviewStatus.RUNNING, now, null);
        var older = data.activeReview(scenario, account, ReviewStatus.QUEUED, now.minusSeconds(30), null);
        var newer = data.activeReview(
                data.onOtherWork(scenario), account, ReviewStatus.RUNNING, now.minusSeconds(10), null);
        var cursor = new AtomicReference<String>();
        get("/my-reviews?size=1")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].reviewId")
                .isEqualTo(newer.getId().toString())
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
                new ItemKind("design.board"),
                BoardRows.board(scenario.workspace().getId()));
        var boardReview = data.activeReview(board, account, ReviewStatus.QUEUED, Instant.now(), account);
        new BoardReviewRows(JdbcClient.create(jdbc)).asBoardReview(boardReview.getId());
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
    void profileListsDurableReviewIds() {
        var r = data.check(scenario, CheckOutcome.MET, Instant.now());
        get("/practice-profile/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].review.id")
                .isEqualTo(r.getReviewId().toString());
    }

    @ParameterizedTest
    @EnumSource(ReviewStatus.class)
    void shouldShowAnOwnRequestReceiptWhenItHasNoChecks(ReviewStatus status) {
        var review = data.requestedReview(
                scenario, status, Objects.requireNonNull(scenario.account().getId()));

        get("/practice-profile/reviews/" + review.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.review.id")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.review.status")
                .isEqualTo(status.name())
                .jsonPath("$.checks.length()")
                .isEqualTo(0)
                .jsonPath("$.feedback.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.item.id")
                .isEqualTo(scenario.item().getId().toString())
                .jsonPath("$.trace.review.id")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.trace.checks.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.events.length()")
                .isEqualTo(0)
                .jsonPath("$.practiceOutcomes.met")
                .isEqualTo(0)
                .jsonPath("$.practiceOutcomes.notMet")
                .isEqualTo(0)
                .jsonPath("$.practiceOutcomes.doesNotApply")
                .isEqualTo(0)
                .jsonPath("$.practiceOutcomes.couldNotDetermine")
                .isEqualTo(0)
                .jsonPath("$.runtime")
                .doesNotExist()
                .jsonPath("$.usage")
                .doesNotExist();
    }

    @Test
    void shouldHideAnEmptyReceiptWhenAnotherMemberRequestedIt() {
        var review = data.requestedReview(
                scenario,
                ReviewStatus.QUEUED,
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId()));
        get("/practice-profile/reviews/" + review.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldNotGrantAnEmptyReceiptThroughAdminAuthority() {
        var review = data.requestedReview(
                scenario,
                ReviewStatus.RUNNING,
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId()));
        http.get()
                .uri(root() + "/practice-profile/reviews/" + review.getId())
                .headers(h ->
                        h.setBearerAuth("mock-jwt-admin-" + scenario.account().getId()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldNotGrantAnOwnReceiptInAnotherWorkspace() {
        var other = data.scenario();
        var review = data.requestedReview(
                other,
                ReviewStatus.QUEUED,
                Objects.requireNonNull(scenario.account().getId()));
        get("/practice-profile/reviews/" + review.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldHideAnUnknownReviewReceipt() {
        get("/practice-profile/reviews/" + UUID.randomUUID())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldLetOnlyTheAuthorStopOrRepeatTheirReview() {
        // The author can open a seeded document. A seeded pull request has no repository, so nobody can open it.
        var document = new ItemKind("outline.document");
        scenario = data.scenario(document, DefinitionTestFixtures.definition(document, "Document", "Check it.", null));
        long workspace = scenario.workspace().getId();
        var author = data.member(workspace);
        var check = data.check(
                new Scenario(scenario.workspace(), author, scenario.practice(), scenario.item()),
                CheckOutcome.MET,
                Instant.now(),
                ReviewStatus.RUNNING);
        UUID review = check.getReviewId();
        UUID run = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            fixtureRows.update("""
                INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,queued_at,last_position)
                VALUES (?,?,?,'{}','[]',now(),0)
                """, workspace, review, run);
            fixtureRows.update("""
                INSERT INTO review_target(id,workspace_id,review_id,run_id,practice_version_id,practice_id,item_id,
                    person_account_id,role,closed_at,check_id)
                SELECT ?,workspace_id,review_id,?,practice_version_id,practice_id,item_id,?,'AUTHOR',now(),id
                FROM review_check WHERE workspace_id=? AND id=?
                """, target, run, author.getId(), workspace, check.getId());
        });
        String stop = "/my-reviews/" + review + "/runs/" + run + "/stop";
        String again = "/my-reviews/" + review + "/runs/" + run + "/targets/" + target + "/again";
        String unknown = "/my-reviews/" + UUID.randomUUID() + "/runs/" + UUID.randomUUID();
        // The owner of the workspace has the rights of an admin.
        for (var other : List.of(data.member(workspace), scenario.account())) {
            assertThat(refusal(other, stop)).isEqualTo(refusal(other, unknown + "/stop"));
            assertThat(refusal(other, again))
                    .isEqualTo(refusal(other, unknown + "/targets/" + UUID.randomUUID() + "/again"));
        }
        assertThat(reviews.findByIdAndWorkspaceId(review, workspace).orElseThrow())
                .satisfies(kept -> assertThat(kept.getStatus()).isEqualTo(ReviewStatus.RUNNING))
                .satisfies(kept -> assertThat(kept.isCancelRequested()).isFalse());
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM review WHERE workspace_id=?", Long.class, workspace))
                .isEqualTo(1);

        // The author passes the check of the run. The seeded document is not stored at a tool, so the request can end
        // later.
        assertThat(post(author, again).expectBody(String.class).returnResult().getResponseBody())
                .isNotNull()
                .doesNotContain("find that run");
        post(author, stop).expectStatus().is2xxSuccessful();
        assertThat(reviews.findByIdAndWorkspaceId(review, workspace).orElseThrow())
                .matches(stopped -> stopped.isCancelRequested() || stopped.getStatus() == ReviewStatus.CANCELLED);
    }

    private WebTestClient.ResponseSpec post(Account account, String path) {
        return http.post()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account.getId()))
                .exchange();
    }

    /** The words of the 404, without what names the request itself. */
    private Map<String, Object> refusal(Account account, String path) {
        var body = new HashMap<>(Objects.requireNonNull(post(account, path)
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
        var other = historyItem(scenario.account(), "github.pull_request", scenario.item());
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
                .jsonPath("$.checks.length()")
                .isEqualTo(0);
    }

    @Test
    void shouldNotTurnAnEventReviewIntoAnOwnRequestReceipt() {
        var review = data.requestedReview(
                scenario,
                ReviewStatus.QUEUED,
                Objects.requireNonNull(scenario.account().getId()));
        review.setOrigin(ReviewOrigin.EVENT);
        review.setRequestedById(null);
        reviews.saveAndFlush(review);
        get("/practice-profile/reviews/" + review.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldKeepAnotherDevelopersResultsOutOfTheRequestersReceipt() {
        var other = new Scenario(
                scenario.workspace(), data.member(scenario.workspace().getId()), scenario.practice(), scenario.item());
        var check = data.check(other, CheckOutcome.NOT_MET, Instant.now());
        var review = reviews.findByIdAndWorkspaceId(
                        check.getReviewId(), scenario.workspace().getId())
                .orElseThrow();
        review.setRequestedById(scenario.account().getId());
        reviews.saveAndFlush(review);

        get("/practice-profile/reviews/" + review.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.checks.length()")
                .isEqualTo(0)
                .jsonPath("$.feedback.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.checks.length()")
                .isEqualTo(0)
                .jsonPath("$.practiceOutcomes.notMet")
                .isEqualTo(0);
    }

    @Test
    void shouldPreserveOwnCheckAccessWhenSomeoneElseRequestedTheReview() {
        var check = data.check(scenario, CheckOutcome.MET, Instant.now());
        var review = reviews.findByIdAndWorkspaceId(
                        check.getReviewId(), scenario.workspace().getId())
                .orElseThrow();
        review.setRequestedById(data.member(scenario.workspace().getId()).getId());
        reviews.saveAndFlush(review);

        get("/practice-profile/reviews/" + review.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.checks.length()")
                .isEqualTo(1)
                .jsonPath("$.checks[0].id")
                .isEqualTo(check.getId().toString());
    }

    @Test
    void shouldKeepEvidenceHiddenWhenTheRequesterReadsItsReceipt() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        Mockito.when(evidenceAuthorization.permitsAll(
                        ArgumentMatchers.anyLong(), ArgumentMatchers.anyCollection(), ArgumentMatchers.any()))
                .thenReturn(Set.of());

        get("/practice-profile/reviews/" + check.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.checks[0].summary")
                .doesNotExist()
                .jsonPath("$.checks[0].problems.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.checks.length()")
                .isEqualTo(0);
    }

    /** The list shows the review, so the review opens, with each outcome and without any words. */
    @Test
    void shouldOpenAListedReviewThatTheReaderDidNotRequestWhenItsEvidenceIsHidden() {
        var check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var review = reviews.findById(check.getReviewId()).orElseThrow();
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
                .jsonPath("$.checks[0].id")
                .isEqualTo(check.getId().toString());

        Mockito.when(evidenceAuthorization.permitsAll(
                        ArgumentMatchers.anyLong(), ArgumentMatchers.anyCollection(), ArgumentMatchers.any()))
                .thenReturn(Set.of());

        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.checks.length()")
                .isEqualTo(0)
                .jsonPath("$.events.length()")
                .isEqualTo(0);
        get("/practice-profile/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].review.id")
                .isEqualTo(review.getId().toString());
        get("/practice-profile/reviews/" + review.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.checks[0].outcome")
                .isEqualTo("NOT_MET")
                .jsonPath("$.checks[0].summary")
                .doesNotExist()
                .jsonPath("$.checks[0].problems.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.events.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.checks.length()")
                .isEqualTo(0);
    }

    @Test
    void foreignReviewIsNotFound() {
        var r = data.check(data.scenario(), CheckOutcome.MET, Instant.now());
        get("/practice-profile/reviews/" + r.getReviewId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void kindFilterIsAppliedBeforePagination() {
        data.check(scenario, CheckOutcome.MET, Instant.now());
        get("/practice-profile/reviews?itemKind=slack.thread&size=1")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0)
                .jsonPath("$.content.length()")
                .isEqualTo(0);
    }

    @Test
    void itemFilterKeepsOnlyTheReviewsOfThatWork() {
        var at = Instant.now();
        var first = data.check(scenario, CheckOutcome.NOT_MET, at);
        var second = data.check(scenario, CheckOutcome.MET, at.plusSeconds(1));
        var other = historyItem(scenario.account(), "github.issue", scenario.item());
        data.check(other, CheckOutcome.MET, at.plusSeconds(2));

        get("/practice-profile/reviews?itemId=" + scenario.item().getId() + "&size=1")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2)
                .jsonPath("$.content[0].review.id")
                .isEqualTo(second.getReviewId().toString());
        get("/practice-profile/reviews?itemId=" + scenario.item().getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].review.id")
                .value(ids -> assertThat(ids)
                        .asInstanceOf(InstanceOfAssertFactories.list(String.class))
                        .containsExactly(
                                second.getReviewId().toString(),
                                first.getReviewId().toString()));
    }

    @Test
    void statusFilterIsAppliedBeforePagination() {
        var at = Instant.now();
        var complete = data.check(scenario, CheckOutcome.MET, at);
        var partial = data.check(
                scenario,
                CheckOutcome.NOT_MET,
                at.plusSeconds(1),
                ReviewStatus.PARTIAL,
                ReviewStopReason.CHECK_WITHHELD);

        get("/practice-profile/reviews?status=PARTIAL&size=1")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].review.id")
                .isEqualTo(partial.getReviewId().toString())
                .jsonPath("$.content[0].review.status")
                .isEqualTo("PARTIAL");
        get("/practice-profile/reviews?status=COMPLETE")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].review.id")
                .isEqualTo(complete.getReviewId().toString());
        get("/practice-profile/reviews?status=PARTIAL&status=COMPLETE&order=OLDEST")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2)
                .jsonPath("$.content[0].review.id")
                .isEqualTo(complete.getReviewId().toString())
                .jsonPath("$.content[1].review.id")
                .isEqualTo(partial.getReviewId().toString());
        get("/practice-profile/reviews?itemKind=slack.thread&itemKind=scm.pull_request")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2);
        get("/practice-profile/reviews?status=FAILED")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
    }

    @Test
    void shouldGiveEachReviewItsPlaceOnTheWorkWhenAFilterHidesTheOthers() {
        var at = Instant.now();
        var complete = data.check(scenario, CheckOutcome.MET, at.minus(Duration.ofDays(40)));
        var partial =
                data.check(scenario, CheckOutcome.NOT_MET, at, ReviewStatus.PARTIAL, ReviewStopReason.CHECK_WITHHELD);

        get("/practice-profile/reviews?status=COMPLETE")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].review.id")
                .isEqualTo(complete.getReviewId().toString())
                .jsonPath("$.content[0].positionOnWork")
                .isEqualTo(1)
                .jsonPath("$.content[0].totalOnWork")
                .isEqualTo(2);
        get("/practice-profile/reviews?since=" + at.minus(Duration.ofDays(30)) + "&order=OLDEST")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].review.id")
                .isEqualTo(partial.getReviewId().toString())
                .jsonPath("$.content[0].positionOnWork")
                .isEqualTo(2)
                .jsonPath("$.content[0].totalOnWork")
                .isEqualTo(2);
    }

    @Test
    void shouldKeepOwnReviewMetadataWhenItsTextIsHidden() {
        data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        Mockito.when(evidenceAuthorization.permitsAll(
                        ArgumentMatchers.anyLong(), ArgumentMatchers.anyCollection(), ArgumentMatchers.any()))
                .thenReturn(Set.of());
        get("/practice-profile/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].checks[0].summary")
                .doesNotExist()
                .jsonPath("$.content[0].checks[0].problems.length()")
                .isEqualTo(0);
    }
}
