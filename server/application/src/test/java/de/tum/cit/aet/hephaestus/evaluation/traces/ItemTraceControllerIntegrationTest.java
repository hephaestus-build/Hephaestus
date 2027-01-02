package de.tum.cit.aet.hephaestus.evaluation.traces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class ItemTraceControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewStarts starts;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    MonitoredPullRequestData monitored;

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
        var item = Objects.requireNonNull(scenario.item().getId());
        get("/evaluation/traces/items/" + item)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(item));
    }

    @Test
    void shouldTellAnAdminWhoCanOpenTheWorkWhyAnEventStartedNoReview(@Autowired @FixtureSql.Rows JdbcTemplate jdbc) {
        scenario = monitored.of(scenario);
        WorkspaceTestFixtures.openRepositories(jdbc, scenario.workspace().getId());
        var workspace = scenario.workspace().getId();
        var item = scenario.item().getId();
        var event = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by) VALUES (?,?,?,'new_version','trace-v1',now(),'WEBHOOK')",
                event,
                workspace,
                item);
        String path = "/evaluation/traces/items/" + item;
        assertThat(body(path))
                .contains("\"state\":\"RECORDED\"", "\"decidedAt\":null")
                .doesNotContain("retryAt");
        OccasionHistory.decide(event, "WAITING", "MODEL_UNAVAILABLE", Instant.parse("2026-09-11T13:15:00Z"));
        assertThat(body(path)).contains("MODEL_UNAVAILABLE").doesNotContain("retryAt");
        when(starts.enabled()).thenReturn(true);
        assertThat(body(path))
                .contains("\"state\":\"WAITING\"", "MODEL_UNAVAILABLE", "\"retryAt\":\"2026-09-11T13:15:00Z\"");

        for (var stored : List.of(
                List.of("WAITING", "CONSENT_WITHHELD"),
                List.of("EXPIRED", "CONSENT_WITHHELD"),
                List.of("WITHHELD", "NO_ACTIVE_PRACTICE"))) {
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .update(
                                    "UPDATE review_occasion SET state=?,reason=? WHERE workspace_id=? AND id=?",
                                    stored.get(0),
                                    stored.get(1),
                                    workspace,
                                    event))
                    .isEqualTo(1);
            assertThat(body(path)).contains(event.toString(), "\"state\":\"" + stored.get(0) + "\"", stored.get(1));
        }
    }

    @Test
    void shouldShowTheReasonOfAnEventOnlyWhileTheAdminCanOpenTheWork(
            @Autowired @FixtureSql.Rows JdbcTemplate jdbc,
            @Autowired AccountRepository accounts,
            @Autowired MembershipService memberships) {
        scenario = monitored.of(scenario);
        long workspace = scenario.workspace().getId();
        var event = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by) VALUES (?,?,?,'new_version','trace-v1',now(),'WEBHOOK')",
                event,
                workspace,
                scenario.item().getId());
        OccasionHistory.decide(event, "WITHHELD", "CONSENT_WITHHELD", null);
        long admin = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Staff", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(scenario.workspace(), admin, WorkspaceRole.ADMIN);

        WorkspaceTestFixtures.openRepositories(jdbc, workspace);
        eventsFor(admin).jsonPath("$.events[0].reason").isEqualTo("CONSENT_WITHHELD");

        WorkspaceTestFixtures.closeRepositories(jdbc, workspace);
        eventsFor(admin)
                .jsonPath("$.events[0].id")
                .isEqualTo(event.toString())
                .jsonPath("$.events[0].state")
                .isEqualTo("WITHHELD")
                .jsonPath("$.events[0].reason")
                .isEmpty();
    }

    private WebTestClient.BodyContentSpec eventsFor(long admin) {
        return http.get()
                .uri(root() + "/evaluation/traces/items/" + scenario.item().getId())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + admin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
    }

    @Test
    void shouldCountAnswersOnceAndKeepTheReasonsForMissingAnswers(
            @Autowired JdbcClient jdbc, @Autowired TransactionTemplate transactions) {
        var member = Objects.requireNonNull(scenario.account().getId());
        var review = data.activeReview(
                scenario,
                member,
                ReviewStatus.RUNNING,
                Instant.now(),
                member,
                ReviewKind.ITEM,
                ReviewVersionKind.ITEM_REVISION,
                ReviewAudience.OPERATIONAL);
        storeQuestion(review, jdbc, transactions);
        var rows = PostgreSQLTestContainer.ownerJdbc();
        for (var reason : List.of("WITHHELD", "UNREADABLE")) {
            assertThat(rows.update("""
                    INSERT INTO reviews.review_not_checked(workspace_id,review_id,criterion_id,item_id,part_type,part_key,reason)
                    SELECT workspace_id,review_id,criterion_id,item_id,'comment',?,?
                    FROM reviews.review_coverage WHERE workspace_id=? AND review_id=? AND item_id=?
                    """, reason, reason, review.getWorkspaceId(), review.getId(), review.getItemId()))
                    .isOne();
        }
        String path = "/evaluation/traces/items/" + review.getItemId();
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.questions.length()")
                .isEqualTo(1)
                .jsonPath("$.questions[0].reviewId")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.questions[0].question")
                .isEqualTo("Does the board say who does what?")
                .jsonPath("$.questions[0].answered")
                .isEqualTo(1)
                .jsonPath("$.questions[0].omissions[0]")
                .isEqualTo("UNREADABLE")
                .jsonPath("$.questions[0].omissions[1]")
                .isEqualTo("WITHHELD");

        rows.update(
                "DELETE FROM reviews.review_not_checked WHERE workspace_id=? AND review_id=?",
                review.getWorkspaceId(),
                review.getId());
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.questions[0].omissions")
                .isEmpty();
    }

    @Test
    void shouldKeepPersonalQuestionsAndAnswerCountsOutOfTheAdminTrace(
            @Autowired JdbcClient jdbc, @Autowired TransactionTemplate transactions) {
        var review = data.requestedReview(
                scenario,
                ReviewStatus.COMPLETE,
                Objects.requireNonNull(scenario.account().getId()));
        String item = "/evaluation/traces/items/" + review.getItemId();
        String own = item + "/mine?reviewId=" + review.getId();
        String before = body(own);
        storeQuestion(review, jdbc, transactions);
        assertThat(body(own)).isEqualTo(before);
        get(item).expectStatus().isOk().expectBody().jsonPath("$.questions").isEmpty();
    }

    private void storeQuestion(Review review, JdbcClient jdbc, TransactionTemplate transactions) {
        transactions.executeWithoutResult(status -> BoardAnswerRows.store(
                jdbc,
                review.getWorkspaceId(),
                review.getId(),
                review.getItemId(),
                Objects.requireNonNullElse(review.getItemVersion(), "revision"),
                "place",
                "A name is missing.",
                Instant.now()));
    }

    @Test
    void foreignItemIsNotFound() {
        var other = data.scenario();
        get("/evaluation/traces/items/" + other.item().getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void ownTraceNeedsAReviewFromTheSelectedItem() {
        var r = data.requestedReview(
                data.onOtherWork(scenario),
                ReviewStatus.COMPLETE,
                Objects.requireNonNull(scenario.account().getId()));
        get("/evaluation/traces/items/" + scenario.item().getId() + "/mine?reviewId=" + r.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldFindTheReviewThatAMemberRequestedOnAnItemButNoBoardReview(
            @Autowired ReviewRepository records, @Autowired BoardStorageData boards) {
        long workspace = Objects.requireNonNull(scenario.workspace().getId());
        // The member is in no check, so only the request can lead to a review.
        long member = Objects.requireNonNull(data.member(workspace).getId());
        var requested = data.requestedReview(scenario, ReviewStatus.COMPLETE, member);
        var board = boards.review(data.onOtherWork(scenario), member, "A board", Instant.now());

        assertThat(records.latestOwnTraceId(workspace, scenario.item().getId(), member))
                .contains(requested.getId());
        assertThat(records.latestOwnTraceId(workspace, board.itemId(), member)).isEmpty();
    }
}
