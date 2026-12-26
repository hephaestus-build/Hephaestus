package de.tum.cit.aet.hephaestus.reviews.profile;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

class PracticeProfileOverviewIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    AccountRepository accounts;

    // The scenario's work has no pull request rows behind it; the real source check is proven elsewhere.
    @MockitoBean
    ScmItemSourceAccess source;

    @Autowired
    PracticeVersionService versions;

    Scenario scenario;

    long reader;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        reader = Objects.requireNonNull(scenario.account().getId());
        when(source.kinds()).thenReturn(Set.of(new ItemKind("scm.pull_request")));
        when(source.permits(any(), any())).thenReturn(true);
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
    void emptyProfileReportsNoLatestReview() {
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.latestReview")
                .isEmpty()
                .jsonPath("$.goingWell")
                .doesNotExist()
                .jsonPath("$.reviewedItems.length()")
                .isEqualTo(0);
    }

    @ParameterizedTest
    @EnumSource(ReviewStatus.class)
    void shouldReportEachPersistedStateInTheReadersOverviewListAndDetail(ReviewStatus status) {
        var review = data.result(scenario, ResultOutcome.MET, Instant.now(), status);
        if (!status.isTerminal()) data.activeJob(review, status.name(), null);

        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.latestReview.status")
                .isEqualTo(status.name());
        get("/practice-profile/reviews?status=" + status)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].review.id")
                .isEqualTo(review.getReviewId().toString())
                .jsonPath("$.content[0].review.status")
                .isEqualTo(status.name());
        get("/practice-profile/reviews/" + review.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.review.status")
                .isEqualTo(status.name());
        var excluded = status == ReviewStatus.QUEUED ? ReviewStatus.RUNNING : ReviewStatus.QUEUED;
        get("/practice-profile/reviews?status=" + excluded)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(0);
    }

    @Test
    void oneMetResultIsTheLatestReview() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.latestReview.reviewId")
                .isEqualTo(result.getReviewId().toString());
    }

    @Test
    void anotherWorkspaceDoesNotPopulateProfile() {
        data.result(data.scenario(), ResultOutcome.NOT_MET, Instant.now());
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.latestReview")
                .isEmpty();
    }

    @Test
    void shouldKeepTheLatestReviewEvenWhenItsEvidenceIsUnavailableOrOutsideTheStandingWindow() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now().minusSeconds(120L * 86400));
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.latestReview.reviewId")
                .isEqualTo(result.getReviewId().toString());
    }

    @Test
    void shouldKeepTheFirstAttemptVisibleAfterPreparationFailsWithoutAnObservation() {
        var review = data.activeReview(scenario, reader, ReviewStatus.QUEUED, Instant.now(), reader);
        for (String status : new String[] {"QUEUED", "RUNNING"}) {
            jdbc.sql("UPDATE review SET status=:status WHERE workspace_id=:ws AND id=:id")
                    .param("status", status)
                    .param("ws", scenario.workspace().getId())
                    .param("id", review.getId())
                    .update();
            get("/practice-profile/overview")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.activeReview.status")
                    .isEqualTo(status)
                    .jsonPath("$.finishedWithoutObservations")
                    .isEmpty();
        }
        stopAttempt(review.getId());

        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.finishedWithoutObservations.reviewId")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.finishedWithoutObservations.status")
                .isEqualTo("FAILED")
                .jsonPath("$.finishedWithoutObservations.progress")
                .isEmpty()
                .jsonPath("$.activeReview")
                .isEmpty()
                .jsonPath("$.latestReview")
                .isEmpty()
                .jsonPath("$.reviewedItems")
                .isEmpty()
                .jsonPath("$.changes")
                .isEmpty();
        get("/practice-profile/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);

        when(source.permits(any(), any())).thenReturn(false);
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.finishedWithoutObservations")
                .isEmpty();
    }

    @Test
    void shouldNotCountThePersonWhoRequestedAnotherMembersReviewAsItsSubject() {
        long other =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        stopAttempt(data.activeReview(scenario, other, ReviewStatus.RUNNING, Instant.now(), reader)
                .getId());
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.finishedWithoutObservations")
                .isEmpty()
                .jsonPath("$.latestReview")
                .isEmpty();
    }

    @Test
    void shouldRetireAStoppedAttemptWhenAReviewRecordsAnObservation() {
        stopAttempt(data.activeReview(
                        scenario, reader, ReviewStatus.RUNNING, Instant.now().minusSeconds(120), null)
                .getId());
        var recorded = data.result(scenario, ResultOutcome.MET, Instant.now());
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.finishedWithoutObservations")
                .isEmpty()
                .jsonPath("$.latestReview.reviewId")
                .isEqualTo(recorded.getReviewId().toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"CHECKS_PENDING", "CONSENT_WITHHELD"})
    void shouldShowNoAttemptWhenPolicyWithholdsTheReadersPractice(String reason) {
        var review = data.activeReview(scenario, reader, ReviewStatus.QUEUED, Instant.now(), null);
        endWithoutResult(review.getId(), reason, "PARTIAL", "READINESS_REFUSED");
        expectNoAttempt();
    }

    @Test
    void shouldShowNoAttemptForAnOutOfScopeAuthorWhenOnlyTheReviewerWasReviewed() {
        var ws = scenario.workspace().getId();
        var reviewer = data.member(ws);
        var kind = new ItemKind("scm.pull_request_review");
        when(source.kinds()).thenReturn(Set.of(scenario.item().getKind(), kind));
        var work = data.onOtherWork(scenario, kind, scenario.item().getId()).item();
        var definition = DefinitionTestFixtures.withReviewOn(
                DefinitionTestFixtures.withAbout(DefinitionTestFixtures.definition(), AboutRole.REVIEWER),
                new ReviewOn(List.of(new ItemEventName("scm.pull_request_review.submitted")), Map.of()));
        var practice = versions.create(
                new PracticeVersionService.NewPractice(ws, "review-quality", kind, definition, null, 0, reader));
        var result = data.result(
                new Scenario(scenario.workspace(), reviewer, practice, work), ResultOutcome.MET, Instant.now());
        jdbc.sql("""
            INSERT INTO review_practice(workspace_id,review_id,practice_id,practice_version_id,level,status,reason)
            VALUES(:ws,:review,:practice,:version,'ITEM','WITHHELD','READINESS_REFUSED')
            """)
                .param("ws", ws)
                .param("review", result.getReviewId())
                .param("practice", scenario.practice().getId())
                .param("version", scenario.practice().getCurrentVersion().getId())
                .update();
        jdbc.sql("""
            INSERT INTO review_item(workspace_id,review_id,practice_id,item_id,item_kind,item_path,item_version,state,reason,detail)
            VALUES(:ws,:review,:practice,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),(SELECT path FROM item WHERE id=:item AND workspace_id=:ws),:version,'WITHHELD','OUTSIDE_REVIEW_SCOPE',jsonb_build_object('developerId',:reader))
            """)
                .param("ws", ws)
                .param("review", result.getReviewId())
                .param("practice", scenario.practice().getId())
                .param("item", work.getId())
                .param("version", result.getItemVersion())
                .param("reader", reader)
                .update();
        expectNoAttempt();
    }

    @Test
    void shouldKeepOnlyTheOriginalObservationWhenARequestReusesIt() {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(120));
        var review = data.activeReview(scenario, reader, ReviewStatus.RUNNING, Instant.now(), reader);
        jdbc.sql("""
            UPDATE review_item SET state='REUSED',result_id=:result
            WHERE workspace_id=:ws AND review_id=:id
            """)
                .param("result", result.getId())
                .param("ws", scenario.workspace().getId())
                .param("id", review.getId())
                .update();
        jdbc.sql("""
            UPDATE review SET status='COMPLETE',completed_at=now()
            WHERE workspace_id=:ws AND id=:id
            """)
                .param("ws", scenario.workspace().getId())
                .param("id", review.getId())
                .update();
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.latestReview.reviewId")
                .isEqualTo(result.getReviewId().toString())
                .jsonPath("$.finishedWithoutObservations")
                .isEmpty()
                .jsonPath("$.activeReview")
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"CANCELLED,CANCELLED_BY_ADMIN", "PARTIAL,RESULT_WITHHELD"})
    void shouldKeepAnAttemptBesideAnEarlierObservationWhenItEndsWithoutAResult(String status, String reason) {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(120));
        var review = data.activeReview(
                scenario, reader, ReviewStatus.RUNNING, Instant.now().minusSeconds(60), reader);
        endWithoutResult(review.getId(), reason, status, reason);
        // Waiting for checks on newer work must not displace a real attempt.
        var waiting = data.activeReview(data.onOtherWork(scenario), reader, ReviewStatus.QUEUED, Instant.now(), null);
        endWithoutResult(waiting.getId(), "CHECKS_PENDING", "PARTIAL", "READINESS_REFUSED");
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.latestReview.reviewId")
                .isEqualTo(result.getReviewId().toString())
                .jsonPath("$.finishedWithoutObservations.reviewId")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.finishedWithoutObservations.status")
                .isEqualTo(status)
                .jsonPath("$.activeReview")
                .isEmpty();
    }

    @Test
    void shouldIgnoreAnAttemptOrderedBeforeTheProfileHistory() {
        var old = Instant.now().minus(OverviewWindow.LOOKBACK).minusSeconds(60);
        stopAttempt(data.activeReview(scenario, reader, ReviewStatus.RUNNING, old, null)
                .getId());
        expectNoAttempt();
    }

    private void expectNoAttempt() {
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.activeReview")
                .isEmpty()
                .jsonPath("$.finishedWithoutObservations")
                .isEmpty()
                .jsonPath("$.latestReview")
                .isEmpty();
    }

    private void stopAttempt(UUID id) {
        endWithoutResult(id, "PREPARATION_FAILED", "FAILED", "PREPARATION_FAILED");
    }

    private void endWithoutResult(UUID id, String reason, String status, String stopReason) {
        jdbc.sql("UPDATE review_item SET state='WITHHELD', reason=:reason WHERE workspace_id=:ws AND review_id=:id")
                .param("reason", reason)
                .param("ws", scenario.workspace().getId())
                .param("id", id)
                .update();
        jdbc.sql("""
            UPDATE review SET status=:status, stop_reason=:stop, completed_at=now() WHERE workspace_id=:ws AND id=:id
            """)
                .param("status", status)
                .param("stop", stopReason)
                .param("ws", scenario.workspace().getId())
                .param("id", id)
                .update();
    }

    @Test
    void shouldReportTheReadersNewestReviewInFlightWhenItHasNoResultYet() {
        data.activeReview(scenario, reader, ReviewStatus.QUEUED, Instant.now().minusSeconds(120), null);
        var newest = data.activeReview(
                scenario, reader, ReviewStatus.RUNNING, Instant.now().minusSeconds(60), null);

        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.activeReview.reviewId")
                .isEqualTo(newest.getId().toString())
                .jsonPath("$.activeReview.status")
                .isEqualTo("RUNNING")
                .jsonPath("$.activeReview.item.id")
                .isEqualTo(Long.toString(scenario.item().getId()))
                .jsonPath("$.latestReview")
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewStatus.class,
            names = {"QUEUED", "RUNNING"})
    void shouldReportThePersistedStateOfAReviewInFlight(ReviewStatus status) {
        var review = data.activeReview(scenario, reader, status, Instant.now(), null);
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.activeReview.reviewId")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.activeReview.status")
                .isEqualTo(status.name());
    }

    @Test
    void shouldShowTheReaderThatTheirReviewContinuesWithHowManyPracticesItEnded() {
        var review = data.continuingReview(scenario, reader, 2, 3);

        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.activeReview.reviewId")
                .isEqualTo(review.getId().toString())
                .jsonPath("$.activeReview.status")
                .isEqualTo("QUEUED")
                .jsonPath("$.activeReview.progress.practicesEnded")
                .isEqualTo(2)
                .jsonPath("$.activeReview.progress.practicesTotal")
                .isEqualTo(3)
                .jsonPath("$.activeReview.progress.continuing")
                .isEqualTo(true);
    }

    @Test
    void shouldNotReportAnotherMembersReviewInFlightEvenWhenTheReaderRequestedIt() {
        long other =
                Objects.requireNonNull(data.member(scenario.workspace().getId()).getId());
        data.activeReview(scenario, other, ReviewStatus.RUNNING, Instant.now(), reader);

        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.activeReview")
                .isEmpty();
    }

    @Test
    void shouldNotReportTheReadersReviewInFlightFromAnotherWorkspace() {
        data.activeReview(data.scenario(), reader, ReviewStatus.RUNNING, Instant.now(), null);

        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.activeReview")
                .isEmpty();
    }

    @Test
    void shouldNotReportAReviewInFlightThatAlreadyRecordedAResultAboutTheReader() {
        var recorded = data.result(scenario, ResultOutcome.MET, Instant.now(), ReviewStatus.RUNNING);
        // Another practice of the same review still waits: its listed item alone does not make the review new.
        jdbc.sql("UPDATE review_item SET state='LISTED',result_id=NULL WHERE review_id=:id")
                .param("id", recorded.getReviewId())
                .update();

        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.latestReview.reviewId")
                .isEqualTo(recorded.getReviewId().toString())
                .jsonPath("$.activeReview")
                .isEmpty();
    }

    @Test
    void shouldNotReportTheReviewInFlightWhenTheReaderMayNotSeeTheWork() {
        data.activeReview(scenario, reader, ReviewStatus.QUEUED, Instant.now(), null);
        when(source.permits(any(), any())).thenReturn(false);

        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.activeReview")
                .isEmpty();
    }

    @Test
    void shouldReportNoModelAndThePracticesEventsWhenNoReviewModelIsSetUp() {
        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviewReadiness.blocker")
                .isEqualTo("NO_MODEL")
                .jsonPath("$.reviewReadiness.events[0]")
                .isEqualTo("scm.pull_request.opened");
    }

    @Test
    void shouldReportNoAiRatherThanTheReviewScopeWhenTheReaderChoseNoAi() {
        var account = accounts.findById(reader).orElseThrow();
        account.setAiChoice(AiChoice.NO_AI);
        account.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(account);

        get("/practice-profile/overview")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviewReadiness.blocker")
                .isEqualTo("NO_AI");
    }
}
