package de.tum.cit.aet.hephaestus.reviews.profile;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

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
                    Collection<ResultFacts> rows = i.getArgument(1);
                    return rows.stream()
                            .filter(r -> r.workspaceId() == ws)
                            .map(ResultFacts::id)
                            .collect(Collectors.toSet());
                });
    }

    @Autowired
    ItemIndexService index;

    @Autowired
    ItemRepository items;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    JdbcTemplate jdbc;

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
        var parentResult = data.result(scenario, ResultOutcome.MET, at);
        var first = historyItem(scenario.account(), "scm.pull_request_review", scenario.item());
        var firstResult = data.result(first, ResultOutcome.NOT_MET, at.plusSeconds(1));
        var second = historyItem(scenario.account(), "scm.pull_request_review", scenario.item());
        var secondResult = data.result(second, ResultOutcome.MET, at.plusSeconds(2));
        var anotherDeveloper =
                historyItem(data.member(scenario.workspace().getId()), "scm.pull_request_review", scenario.item());
        data.result(anotherDeveloper, ResultOutcome.NOT_MET, at.plusSeconds(3));
        data.result(historyItem(scenario.account(), "scm.file", scenario.item()), ResultOutcome.MET, at.plusSeconds(4));
        var otherParent = historyItem(scenario.account(), "scm.pull_request", scenario.item());
        data.result(
                historyItem(scenario.account(), "scm.pull_request_review", otherParent.item()),
                ResultOutcome.NOT_MET,
                at.plusSeconds(5));
        data.result(data.scenario(), ResultOutcome.NOT_MET, at.plusSeconds(6));
        scenario.item().setRemovedAt(at.plusSeconds(7));
        items.saveAndFlush(scenario.item());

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
                                parentResult.getReviewId().toString(),
                                firstResult.getReviewId().toString(),
                                secondResult.getReviewId().toString()));
        get("/practices/items/" + first.item().getId() + "/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].review.id")
                .isEqualTo(firstResult.getReviewId().toString());
    }

    @Test
    void shouldKeepReviewChildEvidenceHiddenInParentHistoryWhenNotAuthorized() {
        var child = historyItem(scenario.account(), "scm.pull_request_review", scenario.item());
        var result = data.result(child, ResultOutcome.NOT_MET, Instant.now());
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
                .isEqualTo(result.getReviewId().toString())
                .jsonPath("$.content[0].results[0].summary")
                .doesNotExist()
                .jsonPath("$.content[0].results[0].problems.length()")
                .isEqualTo(0);
    }

    private Scenario historyItem(Account account, String kind, Item parent) {
        var item = new Item();
        item.setWorkspaceId(scenario.workspace().getId());
        item.setKind(new ItemKind(kind));
        item.setParentId(parent.getId());
        item.setSourceId(UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE);
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        items.saveAndFlush(item);
        var definition = DefinitionTestFixtures.definition(
                item.getKind(), "Historical readback", "Check the captured work.", null);
        if (kind.equals("scm.pull_request_review")) {
            definition = DefinitionTestFixtures.withAbout(
                    DefinitionTestFixtures.withReviewOn(
                            definition,
                            new ReviewOn(List.of(new ItemEventName("scm.pull_request_review.submitted")), Map.of())),
                    AboutRole.REVIEWER);
        } else if (kind.equals("scm.file")) {
            definition = DefinitionTestFixtures.withReviewOn(definition, new ReviewOn(List.of(), Map.of()));
        }
        var practice = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                "history-" + UUID.randomUUID(),
                item.getKind(),
                definition,
                null,
                0,
                account.getId()));
        return new Scenario(scenario.workspace(), account, practice, item);
    }

    @Test
    void shouldListOnlyTheReadersDocumentReview() {
        var ownDocument = historyItem(scenario.account(), "docs.document", scenario.item());
        var otherDocument = historyItem(data.member(scenario.workspace().getId()), "docs.document", scenario.item());
        var at = Instant.now();
        var ownResult = data.result(ownDocument, ResultOutcome.MET, at);
        data.result(otherDocument, ResultOutcome.NOT_MET, at.plusSeconds(1));

        get("/practice-profile/reviews?size=5")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].review.id")
                .isEqualTo(ownResult.getReviewId().toString())
                .jsonPath("$.content[0].review.item.kind")
                .isEqualTo("docs.document")
                .jsonPath("$.content[0].results.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].results[0].outcome")
                .isEqualTo("MET");
    }

    @Test
    void shouldShowAdminsWhichCurrentMembersHadNoReviewsInThePeriod() {
        var other = data.member(scenario.workspace().getId());
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        var window = "/reviewed-work/members?from=2020-01-01T00:00:00Z&to=2099-01-01T00:00:00Z";
        jdbc.update(
                "UPDATE practice SET feedback_mode='OFF' WHERE id=?",
                scenario.practice().getId());
        get(window)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].account.id")
                .isEqualTo(Objects.requireNonNull(scenario.account().getId()).toString())
                .jsonPath("$[0].reviews[0].reviewId")
                .isEqualTo(result.getReviewId().toString())
                .jsonPath("$[1].account.id")
                .isEqualTo(Objects.requireNonNull(other.getId()).toString())
                .jsonPath("$[1].reviews")
                .isEmpty();
        http.get()
                .uri(root() + window)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other.getId()))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldShowOnlyTheReadersObservationAfterTheReviewEndsAndUntilOff() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now(), ReviewStatus.RUNNING);
        var other = data.member(scenario.workspace().getId());
        jdbc.update("""
            INSERT INTO result SELECT (jsonb_populate_record(r,
                jsonb_build_object('id',gen_random_uuid(),'person_account_id',?::bigint))).*
            FROM result r WHERE id=?
            """, other.getId(), result.getId());
        var path = "/practices/items/" + scenario.item().getId() + "/own-trace?reviewId=" + result.getReviewId();
        get("/reviewed-work")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].results")
                .isEmpty();
        get("/reviewed-work?personId=" + other.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].results")
                .isEmpty();
        http.get()
                .uri(root() + "/reviewed-work?personId=" + scenario.account().getId())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other.getId()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results.length()")
                .isEqualTo(0);
        jdbc.update("UPDATE review SET status='COMPLETE',completed_at=now() WHERE id=?", result.getReviewId());
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results.length()")
                .isEqualTo(1)
                .jsonPath("$.results[0].id")
                .isEqualTo(result.getId().toString());
        get("/reviewed-work")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].results.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].results[0].id")
                .isEqualTo(result.getId().toString());
        jdbc.update(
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
    void shouldOpenAReusedObservationFromTheNewerReview() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(10));
        var later = data.activeReview(
                scenario,
                Objects.requireNonNull(scenario.account().getId()),
                ReviewStatus.RUNNING,
                Instant.now(),
                null);
        jdbc.update(
                "UPDATE review_item SET state='REUSED',result_id=? WHERE review_id=?", result.getId(), later.getId());
        jdbc.update("UPDATE review SET status='COMPLETE',completed_at=now() WHERE id=?", later.getId());
        get("/reviewed-work?size=1")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].attempts")
                .isEqualTo(2)
                .jsonPath("$.content[0].reviewId")
                .isEqualTo(later.getId().toString())
                .jsonPath("$.content[0].results[0].id")
                .isEqualTo(result.getId().toString())
                .jsonPath("$.nextCursor")
                .doesNotExist();
        get("/reviewed-work?itemId=" + scenario.item().getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(2)
                .jsonPath("$.content[0].reviewId")
                .isEqualTo(later.getId().toString())
                .jsonPath("$.content[1].results[0].id")
                .isEqualTo(result.getId().toString());
        get("/reviewed-work?itemId=0").expectStatus().isBadRequest();
        get("/practices/items/" + scenario.item().getId() + "/own-trace?reviewId=" + later.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results[0].id")
                .isEqualTo(result.getId().toString());
    }

    @Test
    void shouldPageTheSamePersonsWorkInOnlyTheRequestedWorkspace() {
        var other = data.inAnotherWorkspace(scenario);
        jdbc.update(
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
            get("/practices/items/" + review.getItemId() + "/own-trace?reviewId=" + review.getId())
                    .expectStatus()
                    .isNotFound();
        }
    }

    @Test
    void profileListsDurableReviewIds() {
        var r = data.result(scenario, ResultOutcome.MET, Instant.now());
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
    void shouldShowAnOwnRequestReceiptWhenItHasNoResults(ReviewStatus status) {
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
                .jsonPath("$.results.length()")
                .isEqualTo(0)
                .jsonPath("$.feedback.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.item.id")
                .isEqualTo(scenario.item().getId().toString())
                .jsonPath("$.trace.review.id")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.trace.results.length()")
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
    void shouldLimitAnEmptyReceiptTraceToItsRequestedItem() {
        var review = data.requestedReview(
                scenario,
                ReviewStatus.QUEUED,
                Objects.requireNonNull(scenario.account().getId()));
        var other = historyItem(scenario.account(), "scm.pull_request", scenario.item());
        get("/practices/items/" + other.item().getId() + "/own-trace?reviewId=" + review.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        get("/practices/items/" + scenario.item().getId() + "/own-trace?reviewId=" + review.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.review.id")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.results.length()")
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
    void shouldNotGrantARepositoryScanThroughAnOwnItemRequestReceipt() {
        var repository = index.upsert(new ItemRegistration(
                scenario.workspace().getId(), new ItemKind("scm.repository"), 987_654_321L, null, null));
        var at = Instant.now();
        var review = reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.workspace().getId())
                .itemId(repository.itemId())
                .itemKind(repository.kind().value())
                .kind(ReviewKind.SCAN)
                .origin(ReviewOrigin.REQUEST)
                .versionKind(ReviewVersionKind.REPOSITORY_COMMIT)
                .audience(ReviewAudience.OPERATIONAL)
                .requestedById(Objects.requireNonNull(scenario.account().getId()))
                .status(ReviewStatus.QUEUED)
                .budgetUsd(new BigDecimal("1.0000"))
                .orderedAt(at)
                .createdAt(at)
                .build());

        get("/practice-profile/reviews/" + review.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldKeepAnotherDevelopersResultsOutOfTheRequestersReceipt() {
        var other = new Scenario(
                scenario.workspace(), data.member(scenario.workspace().getId()), scenario.practice(), scenario.item());
        var result = data.result(other, ResultOutcome.NOT_MET, Instant.now());
        var review = reviews.findByIdAndWorkspaceId(
                        result.getReviewId(), scenario.workspace().getId())
                .orElseThrow();
        review.setRequestedById(scenario.account().getId());
        reviews.saveAndFlush(review);

        get("/practice-profile/reviews/" + review.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results.length()")
                .isEqualTo(0)
                .jsonPath("$.feedback.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.results.length()")
                .isEqualTo(0)
                .jsonPath("$.practiceOutcomes.notMet")
                .isEqualTo(0);
    }

    @Test
    void shouldPreserveOwnResultAccessWhenSomeoneElseRequestedTheReview() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        var review = reviews.findByIdAndWorkspaceId(
                        result.getReviewId(), scenario.workspace().getId())
                .orElseThrow();
        review.setRequestedById(data.member(scenario.workspace().getId()).getId());
        reviews.saveAndFlush(review);

        get("/practice-profile/reviews/" + review.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results.length()")
                .isEqualTo(1)
                .jsonPath("$.results[0].id")
                .isEqualTo(result.getId().toString());
    }

    @Test
    void shouldKeepEvidenceHiddenWhenTheRequesterReadsItsReceipt() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        Mockito.when(evidenceAuthorization.permitsAll(
                        ArgumentMatchers.anyLong(), ArgumentMatchers.anyCollection(), ArgumentMatchers.any()))
                .thenReturn(Set.of());

        get("/practice-profile/reviews/" + result.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results[0].summary")
                .doesNotExist()
                .jsonPath("$.results[0].problems.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.results.length()")
                .isEqualTo(0);
    }

    /** The list shows the review, so the review opens, with each outcome and without any words. */
    @Test
    void shouldOpenAListedReviewThatTheReaderDidNotRequestWhenItsEvidenceIsHidden() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var review = reviews.findById(result.getReviewId()).orElseThrow();
        review.setOrigin(ReviewOrigin.EVENT);
        review.setRequestedById(null);
        reviews.saveAndFlush(review);
        var path = "/practices/items/" + scenario.item().getId() + "/own-trace?reviewId=" + review.getId();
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
                .jsonPath("$.results[0].id")
                .isEqualTo(result.getId().toString());

        Mockito.when(evidenceAuthorization.permitsAll(
                        ArgumentMatchers.anyLong(), ArgumentMatchers.anyCollection(), ArgumentMatchers.any()))
                .thenReturn(Set.of());

        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.results.length()")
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
                .jsonPath("$.results[0].outcome")
                .isEqualTo("NOT_MET")
                .jsonPath("$.results[0].summary")
                .doesNotExist()
                .jsonPath("$.results[0].problems.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.events.length()")
                .isEqualTo(0)
                .jsonPath("$.trace.results.length()")
                .isEqualTo(0);
    }

    @Test
    void foreignReviewIsNotFound() {
        var r = data.result(data.scenario(), ResultOutcome.MET, Instant.now());
        get("/practice-profile/reviews/" + r.getReviewId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void kindFilterIsAppliedBeforePagination() {
        data.result(scenario, ResultOutcome.MET, Instant.now());
        get("/practice-profile/reviews?itemKind=chat.thread&size=1")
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
        var first = data.result(scenario, ResultOutcome.NOT_MET, at);
        // One current result per work and practice: the second review replaces the first.
        data.end(first, at.plusMillis(500));
        var second = data.result(scenario, ResultOutcome.MET, at.plusSeconds(1));
        var other = historyItem(scenario.account(), "scm.issue", scenario.item());
        data.result(other, ResultOutcome.MET, at.plusSeconds(2));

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
        var complete = data.result(scenario, ResultOutcome.MET, at);
        data.end(complete, at.plusMillis(500));
        var partial = data.result(
                scenario,
                ResultOutcome.NOT_MET,
                at.plusSeconds(1),
                ReviewStatus.PARTIAL,
                ReviewStopReason.RESULT_WITHHELD);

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
        get("/practice-profile/reviews?itemKind=chat.thread&itemKind=scm.pull_request")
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
        var complete = data.result(scenario, ResultOutcome.MET, at.minus(Duration.ofDays(40)));
        data.end(complete, at.minus(Duration.ofDays(39)));
        var partial = data.result(
                scenario, ResultOutcome.NOT_MET, at, ReviewStatus.PARTIAL, ReviewStopReason.RESULT_WITHHELD);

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
        data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        Mockito.when(evidenceAuthorization.permitsAll(
                        ArgumentMatchers.anyLong(), ArgumentMatchers.anyCollection(), ArgumentMatchers.any()))
                .thenReturn(Set.of());
        get("/practice-profile/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].results[0].summary")
                .doesNotExist()
                .jsonPath("$.content[0].results[0].problems.length()")
                .isEqualTo(0);
    }

    @Test
    void endedResultsStillHaveAReviewHistory() {
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        data.end(r, Instant.now().plusSeconds(1));
        get("/practice-profile/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1);
    }
}
