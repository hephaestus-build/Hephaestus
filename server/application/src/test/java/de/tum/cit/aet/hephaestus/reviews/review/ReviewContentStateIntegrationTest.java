package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The admin review routes show a team review's content to the readers whom the content audience guard lets read its
 * team. Other workspace administrators can read run metadata. A review of an ended submitted version has no content.
 * Each case keeps a person's review as its control.
 */
class ReviewContentStateIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PracticeModelTestFixtures fixtures;

    @Autowired
    private ReviewOverviewRepository overview;

    @Autowired
    private ReviewTimingRepository timing;

    @Autowired
    private ItemRepository items;

    @Autowired
    private ReviewLookupData lookup;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ResultRepository results;

    @Autowired
    private ProblemRepository problems;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private PlatformTransactionManager transactions;

    @MockitoSpyBean
    private SourceSuppressions suppressions;

    private Scenario scm;
    private TeamReviewRows rows;
    private UUID team;
    private long ws;
    private long developer;
    private Instant at;
    private Instant overviewFrom;
    private Result shown;
    private Result ofTeam;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        developer = Objects.requireNonNull(scm.account().getId());
        rows = new TeamReviewRows(jdbc);
        rows.teamMentoring(ws, true);
        team = rows.team(ws, Objects.requireNonNull(data.member(ws).getId()));
        // Yesterday at noon: the overview hides a UTC day with few reviews, so one setup must stay on one day.
        at = Instant.now().truncatedTo(ChronoUnit.DAYS).minus(12, ChronoUnit.HOURS);
        shown = data.operationalResult(scm, ResultOutcome.NOT_MET, at);
        ofTeam = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.minusSeconds(60), at.plusSeconds(60));
        // A hidden review counts at the start of its UTC day (ADR 0125 decision 14).
        overviewFrom = at.truncatedTo(ChronoUnit.DAYS);
        rows.readBy(ofTeam.getReviewId(), team);
    }

    @Test
    void shouldListATeamReviewAsMetadataUntilTheAdministratorJoinsTheTeam() {
        withheld(ofTeam);
        assertHidden(row(body("/practices/reviews?size=100"), ofTeam.getReviewId()));
        joinTeam();
        var teamRow = row(body("/practices/reviews?size=100"), ofTeam.getReviewId());
        assertShown(teamRow);
        assertThat(teamRow.path("feedback").path("withheld").asInt()).isOne();

        removeTeam();
        var page = body("/practices/reviews?size=100");
        var hidden = row(page, ofTeam.getReviewId());
        assertHidden(hidden);
        assertThat(hidden.get("coverage"))
                .as("a hidden review keeps its coverage")
                .isNotEmpty();
        var twin = row(page, shown.getReviewId());
        assertThat(twin.get("contentState").asString()).isEqualTo("SHOWN");
        assertThat(twin.get("practices")).isNotEmpty();
        assertThat(twin.get("results").get("notMet").asInt()).isOne();
        assertThat(twin.get("item").get("label").asString()).isNotEqualTo(ReviewContentStates.WITHHELD_LABEL);
    }

    @Test
    void shouldFindATeamReviewByThePracticeOfItsResultsOnlyForTeamMembers() {
        var byPractice =
                "/practices/reviews?size=100&practiceSlug=" + scm.practice().getSlug();
        assertThat(ids(body(byPractice)))
                .contains(shown.getReviewId().toString())
                .doesNotContain(ofTeam.getReviewId().toString());

        joinTeam();
        assertThat(ids(body(byPractice)))
                .contains(shown.getReviewId().toString(), ofTeam.getReviewId().toString());

        removeTeam();
        assertThat(ids(body(byPractice)))
                .contains(shown.getReviewId().toString())
                .doesNotContain(ofTeam.getReviewId().toString());
    }

    @Test
    void shouldShowATeamReviewsRunMetadataToAnAdministratorOutsideTheTeam() {
        withheld(ofTeam);
        data.job(ofTeam);
        var path = "/practices/reviews/" + ofTeam.getReviewId();
        var hidden = body(path);
        assertHidden(hidden);
        assertThat(hidden.path("usage").isObject()).isTrue();
        assertThat(hidden.path("runtime").path("jobs").get(0).path("status").asString())
                .isEqualTo("COMPLETED");

        joinTeam();
        assertShown(body(path));

        removeTeam();
        var detail = body("/practices/reviews/" + ofTeam.getReviewId());
        assertHidden(detail);
        assertThat(detail.get("usage")).isNotNull();
        assertThat(body("/practices/reviews/" + shown.getReviewId())
                        .get("contentState")
                        .asString())
                .isEqualTo("SHOWN");
        get("/practices/reviews/"
                        + data.result(data.inAnotherWorkspace(scm), ResultOutcome.MET, at)
                                .getReviewId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    /** A job's error text can quote the reviewed work, so a hidden team review's job shows its status only. */
    @Test
    void shouldShowATeamReviewsJobStatusOutsideTheTeamAndErrorTextToTeamMembers() {
        for (var review : new Result[] {ofTeam, shown})
            jdbc.sql("UPDATE review_job SET error_message = 'quoted from the work' WHERE id = :id")
                    .param("id", data.job(review))
                    .update();
        var hiddenJob = body("/practices/reviews/" + ofTeam.getReviewId())
                .path("runtime")
                .path("jobs")
                .get(0);
        assertThat(hiddenJob.path("errorMessage").isNull()).isTrue();
        assertThat(hiddenJob.path("status").asString()).isEqualTo("COMPLETED");

        joinTeam();
        assertThat(body("/practices/reviews/" + ofTeam.getReviewId())
                        .get("runtime")
                        .get("jobs")
                        .get(0)
                        .get("errorMessage")
                        .asString())
                .isEqualTo("quoted from the work");

        removeTeam();
        var teamJob = body("/practices/reviews/" + ofTeam.getReviewId())
                .get("runtime")
                .get("jobs")
                .get(0);
        var twinJob = body("/practices/reviews/" + shown.getReviewId())
                .get("runtime")
                .get("jobs")
                .get(0);

        assertThat(teamJob.get("errorMessage").isNull()).isTrue();
        assertThat(teamJob.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(twinJob.get("errorMessage").asString()).isEqualTo("quoted from the work");
    }

    @Test
    void shouldWithholdJobErrorTextUntilTheSubmittersRestrictionLifts() {
        long submitter = Objects.requireNonNull(data.member(ws).getId());
        var work = teamWork(submitter);
        var result = submitted(work, version(work, 1, submitter));
        var path = "/practices/reviews/" + result.getReviewId();
        String error = "Quoted board text: Return the cobalt cup";
        jdbc.sql("UPDATE review_job SET error_message = :error WHERE id = :id")
                .param("id", data.job(result))
                .param("error", error)
                .update();
        var identity = link(submitter);

        assertHidden(body(path));
        rows.join(ws, work.team(), developer);
        assertThat(body(path)
                        .path("runtime")
                        .path("jobs")
                        .path(0)
                        .path("errorMessage")
                        .asString())
                .isEqualTo(error);

        UUID restriction = restrict(identity);
        var withheld = body(path);
        assertUnavailable(withheld);
        assertUnavailable(row(body("/practices/reviews?size=100"), result.getReviewId()));
        var job = withheld.path("runtime").path("jobs").path(0);
        assertThat(job.path("status").asString()).isEqualTo("COMPLETED");
        assertThat(job.get("errorMessage").isNull()).isTrue();
        assertThat(withheld.toString()).doesNotContain(error);

        jdbc.sql("DELETE FROM project_team_member WHERE team_id = :team AND account_id = :account")
                .param("team", work.team())
                .param("account", developer)
                .update();
        assertHidden(body(path));
        assertHidden(row(body("/practices/reviews?size=100"), result.getReviewId()));
        rows.join(ws, work.team(), developer);

        lift(restriction);

        var restored = body(path);
        assertShown(restored);
        assertThat(restored.path("runtime")
                        .path("jobs")
                        .path(0)
                        .path("errorMessage")
                        .asString())
                .isEqualTo(error);
    }

    @Test
    void shouldWithholdJobErrorTextWhenTheVersionEndsDuringTheAttributionCheck() {
        long submitter = Objects.requireNonNull(data.member(ws).getId());
        var work = teamWork(submitter);
        rows.join(ws, work.team(), developer);
        var version = version(work, 1, submitter);
        var result = submitted(work, version);
        var path = "/practices/reviews/" + result.getReviewId();
        String error = "Quoted board text: Fly the amber kite";
        jdbc.sql("UPDATE review_job SET error_message = :error WHERE id = :id")
                .param("id", data.job(result))
                .param("error", error)
                .update();
        String scriptError = "Script read: the amber kite flies at noon";
        jdbc.sql("""
            INSERT INTO review_job_script_run(job_id,attempt,practice_id,workspace_id,practice_version_id,status,
                script_kind,stop_reason,error,finished_at)
            VALUES(:job,1,:practice,:ws,:version,'FAILED','BUILTIN','ERROR',:error,now())
            """)
                .param("job", data.job(result))
                .param("practice", result.getPracticeId())
                .param("ws", result.getWorkspaceId())
                .param("version", result.getPracticeVersionId())
                .param("error", scriptError)
                .update();
        var visible = body(path);
        assertThat(visible.path("runtime")
                        .path("jobs")
                        .path(0)
                        .path("errorMessage")
                        .asString())
                .isEqualTo(error);
        assertThat(visible.toString()).contains(scriptError);
        // The version ends in its own committed transaction after the detail read it as available.
        var separate = new TransactionTemplate(transactions);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        doAnswer(call -> {
                    separate.executeWithoutResult(status -> end(version));
                    return call.callRealMethod();
                })
                .when(suppressions)
                .suppressed(eq(ws), anyString(), anyCollection());

        var withheld = body(path);

        assertUnavailable(withheld);
        assertThat(withheld.path("runtime")
                        .path("jobs")
                        .path(0)
                        .get("errorMessage")
                        .isNull())
                .isTrue();
        assertThat(withheld.toString()).doesNotContain(error, scriptError);
    }

    @Test
    void shouldLetAnAdministratorCancelATeamReviewOnlyAsATeamMember() {
        var cancelled = data.activeReview(scm, developer, ReviewStatus.QUEUED, Instant.now(), developer);
        rows.readBy(cancelled.getId(), team);
        var active = data.activeReview(scm, developer, ReviewStatus.QUEUED, Instant.now(), developer);
        rows.readBy(active.getId(), team);
        cancel(active.getId()).expectStatus().isNotFound().expectBody(Void.class);
        joinTeam();
        cancel(cancelled.getId()).expectStatus().is2xxSuccessful().expectBody(Void.class);

        removeTeam();
        cancel(active.getId()).expectStatus().isNotFound().expectBody(Void.class);
        cancel(UUID.randomUUID()).expectStatus().isNotFound().expectBody(Void.class);

        assertThat(jdbc.sql("SELECT cancel_requested FROM review WHERE id = :id")
                        .param("id", active.getId())
                        .query(Boolean.class)
                        .single())
                .isFalse();
        var twin = data.activeReview(scm, developer, ReviewStatus.QUEUED, Instant.now(), developer);
        cancel(twin.getId()).expectStatus().is2xxSuccessful().expectBody(Void.class);
    }

    /** A hidden review's job takes no place in the queue's head (ADR 0125 decision 14); a member sees its work. */
    @Test
    void shouldKeepAHiddenJobOutOfTheQueueHeadAndNameTheWorkForMembers() {
        var queued = data.queuedReviewOfOnePerson(data.onOtherWork(scm), developer);
        rows.readBy(queued.getId(), team);
        var twin = data.queuedReviewOfOnePerson(scm, developer);
        assertThat(reviewsOf(body("/practices/reviews/queue").get("head")))
                .doesNotContain(queued.getId().toString());

        joinTeam();
        assertThat(byReview(body("/practices/reviews/queue").get("head"), queued.getId())
                        .get("item")
                        .get("label")
                        .asString())
                .isNotEqualTo(ReviewContentStates.WITHHELD_LABEL);

        removeTeam();
        var head = body("/practices/reviews/queue").get("head");

        assertThat(reviewsOf(head)).doesNotContain(queued.getId().toString());
        assertThat(byReview(head, twin.getId()).get("item").get("label").asString())
                .isNotEqualTo(ReviewContentStates.WITHHELD_LABEL);
    }

    /** The overview counts a team's results and feedback for a reader of the team, and leaves them out otherwise. */
    @Test
    void shouldCountTeamResultsAndFeedbackInTheOverviewOnlyForAReaderOfTheTeam() {
        fixtures.feedback(shown, FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, "Shown feedback");
        fixtures.feedback(ofTeam, FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, "Team feedback");
        data.mark(ofTeam, ResultMarkKind.INCORRECT, developer);
        var from = overviewFrom;
        var to = Instant.now().plusSeconds(60);

        for (var reader : List.of(Map.entry(TeamReaders.parameter(Set.of(team)), 2), Map.entry("{}", 1))) {
            String teams = reader.getKey();
            int expected = reader.getValue();
            assertThat(overview.outcomes(ws, from, to, teams, "{}"))
                    .as(teams)
                    .filteredOn(row -> row.getPracticeId() == null)
                    .singleElement()
                    .satisfies(total -> assertThat(total.getCount()).isEqualTo(expected));
            assertThat(overview.feedback(ws, from, to, teams, "{}"))
                    .as(teams)
                    .filteredOn(row -> row.getPracticeId() == null)
                    .singleElement()
                    .satisfies(total -> assertThat(total.getCount()).isEqualTo(expected));
            // The empty grouping set always gives one total row, also when it counts no mark.
            assertThat(overview.incorrect(ws, from, to, teams, "{}"))
                    .as(teams)
                    .filteredOn(row -> row.getPracticeId() == null)
                    .singleElement()
                    .satisfies(total -> assertThat(total.getCount()).isEqualTo(expected - 1));
            assertThat(overview.buckets(ws, from, to, new Long[] {from.getEpochSecond()}, teams, "{}"))
                    .as(teams)
                    .singleElement()
                    .satisfies(bucket -> {
                        assertThat(bucket.getReviews()).isEqualTo(2);
                        assertThat(bucket.getResults()).isEqualTo(expected);
                        assertThat(bucket.getFeedback()).isEqualTo(expected);
                    });
        }
    }

    @Test
    void shouldCountTeamRunsInTheOverviewAndLimitTheirOutcomesToMembers() {
        // Five reviews of each audience, so that each figure is shown.
        var teamResults = new ArrayList<>(List.of(ofTeam));
        for (int i = 0; i < 4; i++) {
            shownResult();
            var another = shownResult();
            rows.readBy(another.getReviewId(), team);
            teamResults.add(another);
        }
        teamResults.forEach(result -> {
            data.mark(result, ResultMarkKind.INCORRECT, developer);
            withheld(result);
        });
        var path = "/practices/reviews/overview?from=" + overviewFrom + "&to=" + at.plusSeconds(120);
        var outside = body(path);
        assertThat(outside.path("reviews").path("complete").asInt()).isEqualTo(10);
        assertThat(outside.path("resultsMarkedIncorrect").asInt()).isZero();
        assertThat(outside.path("results").path("notMet").asInt()).isEqualTo(5);
        assertThat(outside.path("feedback").path("withheld").asInt()).isZero();

        joinTeam();
        var inside = body(path);
        assertThat(inside.path("reviews")).isEqualTo(outside.path("reviews"));
        assertThat(inside.path("resultsMarkedIncorrect").asInt()).isEqualTo(5);
        assertThat(inside.path("results").path("notMet").asInt()).isEqualTo(10);
        assertThat(inside.path("feedback").path("withheld").asInt()).isEqualTo(5);
    }

    @Test
    void shouldCountTeamFeedbackWithheldAfterMergeOnlyForAReaderOfTheTeam() {
        withheldAfterMerge(shown);
        withheldAfterMerge(ofTeam);
        var from = at.minusSeconds(3600);
        var to = Instant.now().plusSeconds(60);

        assertThat(timing.withheldAfterMerge(ws, from, to, TeamReaders.parameter(Set.of(team)), "{}")
                        .getPieces())
                .isEqualTo(2);
        assertThat(timing.withheldAfterMerge(ws, from, to, "{}", "{}").getPieces())
                .isOne();
    }

    /**
     * Both reviews are on one merged pull request. The range leaves out the setup's reviews.
     */
    @Test
    void shouldCountTeamFeedbackWithheldAfterMergeOnlyWhenTheAdministratorIsATeamMember() {
        var recent = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(60);
        // One pull request: the fixture names each repository alike, and a workspace monitors a name once.
        var merged = onMergedPullRequest(recent);
        // Five reviews of each audience, so that each figure is shown. One open result per practice and item, and the
        // timing route reads reviews and feedback, not results, so each earlier result ends.
        for (int i = 0; i < 10; i++) {
            var result = data.result(merged, ResultOutcome.NOT_MET, recent);
            jdbc.sql("UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = :id")
                    .param("id", result.getId())
                    .update();
            if (i >= 5) {
                rows.readBy(result.getReviewId(), team);
            }
            withheldAfterMerge(result, recent);
        }
        var range = "/practices/reviews/timing?from=" + recent.minusSeconds(600) + "&to="
                + Instant.now().plusSeconds(60);

        var outside = body(range);
        assertThat(outside.path("feedbackWithheldAsMerged").asLong()).isEqualTo(5);
        assertThat(outside.path("finishedAfterMerge").asLong()).isEqualTo(5);

        joinTeam();
        var inside = body(range);
        assertThat(inside.path("feedbackWithheldAsMerged").asLong()).isEqualTo(10);
        assertThat(inside.path("finishedAfterMerge").asLong()).isEqualTo(10);
    }

    /** A team review's stage times are exact, so only a member of its team reads them (ADR 0125 decision 14). */
    @Test
    void shouldTimeATeamReviewOnlyForTheMembersOfItsTeam() {
        // Five of the person's reviews, so that the figures without the team's review are shown.
        var timed = new ArrayList<>(List.of(shown, ofTeam));
        for (int i = 0; i < 4; i++) {
            timed.add(shownResult());
        }
        for (var result : timed) {
            JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                    .sql("INSERT INTO composition_record (id, workspace_id, review_id, public_review_at)"
                            + " SELECT gen_random_uuid(), workspace_id, id, completed_at FROM review WHERE id = :id")
                    .param("id", result.getReviewId())
                    .update();
            rows.postedCopy(result, rows.feedback(result.getReviewId(), result, "ON_WORK", "DELIVERED", null, true));
            rows.feedback(result.getReviewId(), result, "PRACTICE_PAGE", "DELIVERED", null, true);
        }
        var range = "/practices/reviews/timing?from=" + at.minusSeconds(120) + "&to=" + at.plusSeconds(120);
        var outside = body(range);
        for (var stage : List.of("finished", "posted", "read", "total"))
            assertThat(outside.path(stage).path("count").asInt()).as(stage).isEqualTo(5);

        joinTeam();
        var inside = body(range);
        for (var stage : List.of("finished", "posted", "read", "total"))
            assertThat(inside.path(stage).path("count").asInt()).as(stage).isEqualTo(6);
    }

    @Test
    void shouldReadAReviewOfAnEndedVersionAsEvidenceNoLongerAvailable() {
        var board = teamWork();
        var available = submitted(board, version(board, 1));
        var withdrawn = version(board, 2);
        var ofWithdrawn = submitted(board, withdrawn);
        var expired = version(board, 3);
        var ofExpired = submitted(board, expired);
        end(withdrawn);
        jdbc.sql("UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = :id")
                .param("id", expired)
                .update();
        var removed = teamWork();
        var ofRemoved = submitted(removed, version(removed, 1));
        jdbc.sql("UPDATE team_item SET removed_at = now() WHERE id = :id")
                .param("id", removed.teamItem())
                .update();

        var page = body("/practices/reviews?size=100");

        // The reader is a member of this team and staff: a review of an available version shows its content.
        assertShown(row(page, available.getReviewId()));
        for (var ended : new Result[] {ofWithdrawn, ofExpired, ofRemoved}) {
            assertUnavailable(row(page, ended.getReviewId()));
            assertUnavailable(body("/practices/reviews/" + ended.getReviewId()));
        }
        assertThat(row(page, shown.getReviewId()).get("contentState").asString())
                .isEqualTo("SHOWN");
    }

    @Test
    void shouldKeepAnEndedTeamReviewHiddenUntilTheAdministratorJoinsTheTeam() {
        var work = teamWork();
        var version = version(work, 1);
        var review = submitted(work, version);
        jdbc.sql("DELETE FROM project_team_member WHERE team_id = :team AND account_id = :account")
                .param("team", work.team())
                .param("account", developer)
                .update();
        var list = "/practices/reviews?size=100";
        var detail = "/practices/reviews/" + review.getReviewId();
        var before = row(body(list), review.getReviewId());
        assertHidden(before);
        var coverage = before.get("coverage");
        assertThat(coverage).isNotEmpty();

        end(version);

        for (var hidden : List.of(row(body(list), review.getReviewId()), body(detail))) {
            assertHidden(hidden);
            assertThat(hidden.get("coverage")).isEqualTo(coverage);
        }

        rows.join(ws, work.team(), developer);
        assertUnavailable(row(body(list), review.getReviewId()));
        assertUnavailable(body(detail));
    }

    @Test
    void shouldReadAReviewThatNamesNoAvailableVersionAsUnavailable() {
        var board = teamWork();
        version(board, 1);
        var unknown = submitted(board, UUID.randomUUID().toString());
        var unparsed = submitted(board, "version-1");
        // A writer defect: a review that says it read a submitted version of work that no team submits.
        var notTeamWork = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at);
        markSubmitted(notTeamWork.getReviewId(), board.team());

        var page = body("/practices/reviews?size=100");

        for (var review : new Result[] {unknown, unparsed, notTeamWork})
            assertUnavailable(row(page, review.getReviewId()));
    }

    @Test
    void shouldOmitWithdrawnResultsAndProblemsAndAnswerGoneById() {
        var work = teamWork();
        var version = version(work, 1);
        var result = submitted(work, version);
        end(version);

        assertOutputGone(result);
        assertThat(ids(body("/practices/reviews?size=100&practiceSlug="
                        + scm.practice().getSlug())))
                .contains(shown.getReviewId().toString())
                .doesNotContain(result.getReviewId().toString());
    }

    @Test
    void shouldOmitPastExpiryResultsAndProblemsBeforeTheVersionStateChanges() {
        var work = teamWork();
        var version = version(work, 1);
        var result = submitted(work, version);
        jdbc.sql("UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = :id")
                .param("id", version)
                .update();

        assertOutputGone(result);
    }

    @Test
    void shouldOmitResultsAndProblemsOfAnUnnameableVersion() {
        assertOutputGone(submitted(teamWork(), "version-1"));
    }

    @Test
    void shouldPageOverOnlyTheResultsAndFeedbackThatTeamMembersCanRead() {
        joinTeam();
        var work = teamWork();
        var available = submitted(work, version(work, 1).toString(), at.plusSeconds(120));
        var version = version(work, 2);
        var ended = submitted(work, version.toString(), at.plusSeconds(180));
        var filter = "?from=" + at.minusSeconds(1) + "&to=" + at.plusSeconds(240);
        var resultList = "/practices/reviews/results" + filter;
        var feedbackList = "/practices/reviews/feedback";
        var availableFeedback = withheld(available);
        var shownFeedback = withheld(shown);
        var endedFeedback = withheld(ended);

        assertThat(ids(body(resultList + "&size=1")))
                .containsExactly(ended.getId().toString());
        assertThat(ids(body(feedbackList + filter + "&size=1"))).containsExactly(endedFeedback.toString());
        end(version);

        var first = body(resultList + "&size=1");
        var second = body(resultList + "&size=1&page=1");
        assertThat(ids(first)).containsExactly(available.getId().toString());
        assertThat(ids(second)).containsExactly(ofTeam.getId().toString());
        var third = body(resultList + "&size=1&page=2");
        assertThat(ids(third)).containsExactly(shown.getId().toString());
        for (var page : List.of(first, second, third))
            assertThat(page.get("totalElements").asLong()).isEqualTo(3);

        var firstFeedback = body(feedbackList + filter + "&size=1");
        var secondFeedback = body(feedbackList + filter + "&size=1&page=1");
        assertThat(ids(firstFeedback)).containsExactly(availableFeedback.toString());
        assertThat(ids(secondFeedback)).containsExactly(shownFeedback.toString());
        assertThat(firstFeedback.get("totalElements").asInt()).isEqualTo(2);
        assertThat(secondFeedback.get("totalElements").asInt()).isEqualTo(2);
        var locations = body(feedbackList + "/locations" + filter);
        assertThat(StreamSupport.stream(locations.spliterator(), false)
                        .mapToInt(row -> row.get("count").asInt())
                        .sum())
                .isEqualTo(firstFeedback.get("totalElements").asInt());

        for (var scope :
                List.of(filter, filter + "&practiceSlug=" + scm.practice().getSlug())) {
            var counts = body("/practices/reviews/tab-counts" + scope);
            assertThat(counts.get("reviews").asLong())
                    .isEqualTo(body("/practices/reviews" + scope + "&size=1")
                            .get("totalElements")
                            .asLong());
            assertThat(counts.get("results").asLong())
                    .isEqualTo(body(resultList.replace(filter, scope) + "&size=1")
                            .get("totalElements")
                            .asLong());
            assertThat(counts.get("problems").asLong())
                    .isEqualTo(body("/practices/reviews/problems" + scope + "&openOnly=false&size=1")
                            .get("totalElements")
                            .asLong());
            assertThat(counts.get("feedback").asLong())
                    .isEqualTo(body(feedbackList + scope + "&size=1")
                            .get("totalElements")
                            .asLong());
        }
        var counts = body("/practices/reviews/tab-counts" + filter);
        assertThat(counts.get("results").asLong()).isEqualTo(3);
        assertThat(counts.get("feedback").asLong()).isEqualTo(2);
    }

    @Test
    void shouldWithholdFeedbackThatRestsOnAnEndedVersion() {
        var work = teamWork();
        var version = version(work, 1);
        var ended = submitted(work, version);
        // Keep the feedback's own review available, so only its basis can make it unavailable.
        var available = submitted(work, version(work, 2).toString());
        var feedback = rows.feedback(available.getReviewId(), ended, "ON_WORK", "WITHHELD", "ITEM_MERGED", false);
        var directFeedback = withheld(ended);
        var control = withheld(shown);
        var path = "/practices/reviews/feedback";
        var filter = "?reviewId=" + available.getReviewId();
        assertThat(ids(body(path + filter))).containsExactly(feedback.toString());

        end(version);

        assertThat(ids(body(path + "?size=100")))
                .contains(control.toString())
                .doesNotContain(feedback.toString(), directFeedback.toString());
        assertThat(body(path + filter).get("totalElements").asLong()).isZero();
        assertThat(body(path + "/locations" + filter)).isEmpty();
        assertThat(body(path + "/reasons" + filter)).isEmpty();
        assertGone(path + "/" + feedback);
        assertGone(path + "/" + directFeedback);
        assertGone(path + "/" + feedback + "/decisions");
        assertGone("/practices/reviews/lineage?kind=FEEDBACK&feedbackId=" + feedback);
        assertThat(body("/practices/reviews/" + available.getReviewId())
                        .get("feedback")
                        .get("withheld")
                        .asInt())
                .isZero();
    }

    @Test
    void shouldOmitEndedContentFromOverviewTimingAndSummaryCounts() {
        var work = teamWork();
        var version = version(work, 1);
        var ended = submitted(work, version);
        withheldAfterMerge(ended);
        withheldAfterMerge(shown);
        data.mark(ended, ResultMarkKind.INCORRECT, developer);
        // A single unmarked observation would withhold the containing overview breakdown.
        data.mark(shown, ResultMarkKind.INCORRECT, developer);
        // Five more reviews that stay, so that each figure is shown before and after the version ends.
        for (int i = 0; i < 5; i++) {
            var stays = shownResult();
            data.mark(stays, ResultMarkKind.INCORRECT, developer);
            withheldAfterMerge(stays);
        }
        var filter = "?from=" + at.minusSeconds(1) + "&to=" + at.plusSeconds(1);
        var overviewPath = "/practices/reviews/overview" + filter;
        var timingPath = "/practices/reviews/timing" + filter;
        var before = body(overviewPath);
        var timingBefore = body(timingPath);
        var summaryPath = "/practices/reviews/" + ended.getReviewId();
        assertThat(body(summaryPath).get("feedback").get("withheld").asInt()).isOne();

        end(version);

        var after = body(overviewPath);
        assertThat(after.get("results").get("notMet").asInt())
                .isEqualTo(before.get("results").get("notMet").asInt() - 1);
        assertThat(after.get("feedback").get("withheld").asInt())
                .isEqualTo(before.get("feedback").get("withheld").asInt() - 1);
        assertThat(after.get("resultsMarkedIncorrect").asInt())
                .isEqualTo(before.get("resultsMarkedIncorrect").asInt() - 1);
        assertThat(body(timingPath).get("feedbackWithheldAsMerged").asLong())
                .isEqualTo(timingBefore.get("feedbackWithheldAsMerged").asLong() - 1);
        var review = body(summaryPath);
        assertUnavailable(review);
        assertThat(review.get("feedback").get("withheld").asInt()).isZero();
        assertThat(body("/practices/reviews/" + shown.getReviewId())
                        .get("feedback")
                        .get("withheld")
                        .asInt())
                .isOne();
    }

    /** Each read of team content asks the same check, so a restriction withholds what an ended version does. */
    @Test
    void shouldWithholdTheContentOfARestrictedSubmittersWorkFromEveryTeamRead() {
        long submitter = Objects.requireNonNull(data.member(ws).getId());
        var identity = link(submitter);
        var work = teamWork(submitter);
        rows.join(ws, work.team(), developer);
        var version = version(work, 1, submitter);
        var result = submitted(work, version);
        var feedback = withheld(result);
        withheldAfterMerge(result);
        data.mark(result, ResultMarkKind.INCORRECT, developer);
        // Each figure rests on five reviews or more in every state, so the floor withholds none (ADR 0125 decision 14).
        // Another team's work stays outside the restriction and the end.
        var others = teamWork(developer);
        for (int number = 1; number <= 5; number++) {
            var other = submitted(others, version(others, number));
            withheld(other);
            withheldAfterMerge(other);
            data.mark(other, ResultMarkKind.INCORRECT, developer);
        }
        for (int i = 0; i < 4; i++) shownResult();
        var filter = "?from=" + at.minusSeconds(1) + "&to=" + at.plusSeconds(1);
        var overviewPath = "/practices/reviews/overview" + filter;
        var timingPath = "/practices/reviews/timing" + filter;
        var before = body(overviewPath);
        var timingBefore = body(timingPath);
        assertThat(ids(body("/practices/reviews/feedback?size=100"))).contains(feedback.toString());

        UUID restriction = restrict(identity);

        assertOutputGone(result);
        assertGone("/practices/reviews/feedback/" + feedback);
        assertGone("/practices/reviews/feedback/" + feedback + "/decisions");
        assertGone("/practices/reviews/lineage?kind=FEEDBACK&feedbackId=" + feedback);
        assertThat(ids(body("/practices/reviews/feedback?size=100"))).doesNotContain(feedback.toString());
        var withheldCounts = counts(body(overviewPath), body(timingPath));
        var counts = counts(before, timingBefore);
        for (int i = 0; i < counts.size(); i++)
            assertThat(withheldCounts.get(i)).as("count %d", i).isLessThan(counts.get(i));
        assertUnavailable(body("/practices/reviews/" + result.getReviewId()));

        lift(restriction);

        get("/practices/reviews/results/" + result.getId()).expectStatus().isOk();
        assertThat(counts(body(overviewPath), body(timingPath))).isEqualTo(counts);
        // An ended version leaves out the same content as the restriction did.
        end(version);
        assertThat(counts(body(overviewPath), body(timingPath))).isEqualTo(withheldCounts);
    }

    /** The overview and timing counts that the withheld work feeds. */
    private static List<Long> counts(JsonNode overview, JsonNode timing) {
        return List.of(
                overview.get("results").get("notMet").asLong(),
                overview.get("feedback").get("withheld").asLong(),
                overview.get("resultsMarkedIncorrect").asLong(),
                timing.get("feedbackWithheldAsMerged").asLong());
    }

    @Test
    void shouldCountOnlyIndividuallyShownReviewsInContentAndTimingFiguresUnderAdr0167() {
        var inWindow = at.truncatedTo(ChronoUnit.DAYS).minus(7, ChronoUnit.DAYS).plusSeconds(3600);
        var range = "?from=" + inWindow.minusSeconds(1) + "&to=" + inWindow.plusSeconds(1);
        var reviewsPath = "/practices/reviews";
        var overviewPath = reviewsPath + "/overview" + range;
        var timingPath = reviewsPath + "/timing" + range;

        // ADR 0167's premise: each review counted in a content or timing figure can be opened on its own.
        for (int i = 0; i < 5; i++) {
            var control = data.operationalResult(data.onOtherWork(scm), ResultOutcome.NOT_MET, inWindow);
            withheldAfterMerge(control, inWindow);
            data.mark(control, ResultMarkKind.INCORRECT, developer);
            assertShown(body(reviewsPath + "/" + control.getReviewId()));
        }
        var beforeOverview = body(overviewPath);
        var beforeTiming = body(timingPath);
        assertThat(beforeOverview.at("/results/notMet").asInt()).isEqualTo(5);
        assertThat(beforeOverview.at("/resultsMarkedIncorrect").asInt()).isEqualTo(5);
        assertThat(beforeOverview.at("/feedback/withheld").asInt()).isEqualTo(5);
        assertThat(beforeTiming.at("/finished/count").asInt()).isEqualTo(5);
        assertThat(beforeTiming.at("/feedbackWithheldAsMerged").asInt()).isEqualTo(5);

        var hidden = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, inWindow);
        rows.readBy(hidden.getReviewId(), team);
        withheldAfterMerge(hidden, inWindow);
        data.mark(hidden, ResultMarkKind.INCORRECT, developer);
        assertHidden(body(reviewsPath + "/" + hidden.getReviewId()));

        var work = teamWork();
        var version = version(work, 1);
        var ended = submitted(work, version.toString(), inWindow);
        withheldAfterMerge(ended, inWindow);
        data.mark(ended, ResultMarkKind.INCORRECT, developer);
        end(version);
        assertUnavailable(body(reviewsPath + "/" + ended.getReviewId()));

        var afterOverview = body(overviewPath);
        for (var field : List.of("results", "resultsMarkedIncorrect", "feedback", "practices")) {
            assertThat(afterOverview.get(field)).as(field).isEqualTo(beforeOverview.get(field));
        }
        assertThat(body(timingPath)).isEqualTo(beforeTiming);
    }

    @Test
    void shouldKeepAnEndedVersionUnknownToAReaderOutsideItsAudience() {
        var work = teamWork();
        var version = version(work, 1);
        var ended = submitted(work, version);
        var feedback = withheld(ended);
        end(version);
        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :team")
                .param("team", work.team())
                .update();

        for (var path : outputDetails(ended))
            get(path).expectStatus().isNotFound().expectBody(Void.class);
        get("/practices/reviews/feedback/" + feedback)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(ids(body("/practices/reviews/results?size=100")))
                .contains(shown.getId().toString())
                .doesNotContain(ended.getId().toString());
    }

    @Test
    void shouldExcludeAnEndedTeamResultFromPracticeProfileStandings() {
        markSubmitted(ofTeam.getReviewId(), team);

        assertThat(results.forDevelopersSince(ws, List.of(developer), Instant.EPOCH, false, false))
                .extracting(result -> result.id())
                .contains(shown.getId())
                .doesNotContain(ofTeam.getId());
    }

    @Test
    void shouldExcludeAnEndedTeamReviewFromPlacesOnWork() {
        markSubmitted(ofTeam.getReviewId(), team);

        assertThat(results.placesOnWork(ws, developer, List.of(shown.getReviewId(), ofTeam.getReviewId())))
                .containsOnlyKeys(shown.getReviewId());
    }

    @Test
    void shouldCheckSubmittedVersionsOncePerStaffRequestAtTwoAndTwentyReviews() {
        var work = teamWork();
        var pinned = version(work, 1);
        var selected = submitted(work, pinned.toString(), at.plusSeconds(120));
        end(pinned);
        submitted(work, version(work, 2).toString(), at.plusSeconds(121));
        var feedback = withheld(shown);
        var paths = List.of(
                "/practices/reviews/results?size=32",
                "/practices/reviews/feedback/locations",
                "/practices/reviews/feedback/" + feedback,
                "/practices/reviews?size=32&practiceSlug=" + scm.practice().getSlug());
        var small = paths.stream().map(this::checkedReadCost).toList();

        for (int i = 3; i <= 20; i++) {
            var version = version(work, i);
            submitted(work, version.toString(), at.plusSeconds(120 + i));
            end(version);
        }

        assertThat(paths.stream().map(this::checkedReadCost).toList()).containsExactlyElementsOf(small);
        assertGone("/practices/reviews/results/" + selected.getId());
    }

    @Test
    void shouldSkipSubmittedVersionReadsWhenNoTeamIsReadable() {
        var work = teamWork();
        var version = version(work, 1);
        submitted(work, version);
        end(version);
        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :team")
                .param("team", work.team())
                .update();
        removeTeam();

        var request = requests.measure(
                http,
                client -> get(client, "/practices/reviews/results?size=32")
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content[0].id")
                        .isEqualTo(shown.getId().toString()));
        assertThat(request.sql()).noneMatch(ReviewContentStateIntegrationTest::candidateQuery);
        assertThat(request.sql()).noneMatch(ReviewContentStateIntegrationTest::submittedVersionQuery);
    }

    @Test
    void shouldSkipTheVersionPortWhenReadableTeamsHaveNoSubmittedReviews() {
        joinTeam();
        var request = requests.measure(
                http,
                client -> get(client, "/practices/reviews/results?size=32")
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content[?(@.id=='" + ofTeam.getId() + "')]")
                        .exists());
        assertThat(request.sql())
                .filteredOn(ReviewContentStateIntegrationTest::candidateQuery)
                .hasSize(1);
        assertThat(request.sql()).noneMatch(ReviewContentStateIntegrationTest::submittedVersionQuery);
    }

    private long checkedReadCost(String path) {
        var request = requests.measure(
                http, client -> get(client, path).expectStatus().isOk().expectBody(Void.class));
        assertThat(request.sql())
                .as(path)
                .filteredOn(ReviewContentStateIntegrationTest::candidateQuery)
                .hasSize(1);
        // A review page reads its versions again after its counts (ReviewContentStates.forReader), so it asks twice.
        int versionReads = path.startsWith("/practices/reviews?") ? 2 : 1;
        assertThat(request.sql())
                .as(path)
                .filteredOn(ReviewContentStateIntegrationTest::submittedVersionQuery)
                .hasSize(versionReads);
        // The claim is that the count does not grow with the team reviews; the caller compares 2 with 20.
        assertThat(request.statements()).as(path).isPositive();
        return request.statements();
    }

    private static boolean candidateQuery(String sql) {
        return sql.toLowerCase(Locale.ROOT).contains("q.audience = 'team' and q.version_kind = 'submitted_version'");
    }

    private static boolean submittedVersionQuery(String sql) {
        return sql.toLowerCase(Locale.ROOT).contains("from team_item_version where");
    }

    /** The result of another operational review, on other work, that every reader of the workspace reads. */
    private Result shownResult() {
        return data.operationalResult(data.onOtherWork(scm), ResultOutcome.NOT_MET, at);
    }

    private UUID withheld(Result result) {
        return rows.feedback(result.getReviewId(), result, "ON_WORK", "WITHHELD", "ITEM_MERGED", false);
    }

    private void assertOutputGone(Result result) {
        for (var path : outputDetails(result)) assertGone(path);
        assertGone("/practices/reviews/lineage?kind=RESULT&resultId=" + result.getId());
        assertGone("/practices/reviews/lineage?kind=REVIEW&reviewId=" + result.getReviewId());
        assertGone("/practices/reviews/" + result.getReviewId() + "/feedback-checks");
        for (String path : List.of("/practices/reviews/results?", "/practices/reviews/problems?openOnly=false&")) {
            assertThat(body(path + "reviewId=" + result.getReviewId())
                            .get("totalElements")
                            .asLong())
                    .isZero();
            assertThat(body(path + "reviewId=" + shown.getReviewId())
                            .get("totalElements")
                            .asLong())
                    .isOne();
        }
    }

    private List<String> outputDetails(Result result) {
        var problem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(ws, result.getId())
                .getFirst();
        return List.of(
                "/practices/reviews/results/" + result.getId(),
                "/practices/reviews/results/" + result.getId() + "/marks",
                "/practices/reviews/problems/" + problem.getId());
    }

    private void assertGone(String path) {
        get(path)
                .expectStatus()
                .isEqualTo(HttpStatus.GONE)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Evidence no longer available");
    }

    /** The admin routes answer a member who is neither staff nor in the team as before: they are for admins only. */
    @Test
    void shouldRefuseAMemberWhoIsNotStaffOnEveryRouteAsBefore() {
        var member = data.member(ws);
        String token = "mock-jwt-member-" + member.getId();
        for (var path : new String[] {
            "/practices/reviews?size=100", "/practices/reviews/" + ofTeam.getReviewId(), "/practices/reviews/queue"
        })
            http.get()
                    .uri(root() + path)
                    .headers(h -> h.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isForbidden();
        http.post()
                .uri(root() + "/practices/reviews/" + ofTeam.getReviewId() + "/cancel")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isForbidden();
    }

    private static void assertShown(JsonNode review) {
        assertThat(review.get("contentState").asString()).isEqualTo("SHOWN");
        assertThat(review.get("practices")).isNotEmpty();
        assertThat(review.get("results").isNull()).isFalse();
        assertThat(review.get("item").get("label").asString()).isNotEqualTo(ReviewContentStates.WITHHELD_LABEL);
    }

    private void joinTeam() {
        rows.join(ws, team, developer);
    }

    private void removeTeam() {
        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :team")
                .param("team", team)
                .update();
    }

    private static void assertHidden(JsonNode review) {
        assertThat(review.get("contentState").asString()).isEqualTo("HIDDEN");
        assertWithheld(review);
        assertThat(review.path("feedback"))
                .isNotEmpty()
                .allSatisfy(count -> assertThat(count.asInt()).isZero());
    }

    private static void assertUnavailable(JsonNode review) {
        assertThat(review.get("contentState").asString()).isEqualTo("UNAVAILABLE");
        assertWithheld(review);
        assertThat(review.get("coverage")).as("never zero coverage").isEmpty();
    }

    /** What both states leave out: practices, outcome counts, and what names the work or its version. */
    private static void assertWithheld(JsonNode review) {
        assertThat(review.get("practices")).isEmpty();
        assertThat(review.get("results").isNull()).isTrue();
        assertThat(review.get("itemVersion").isNull()).isTrue();
        assertThat(review.get("startedBy").isNull()).isTrue();
        var item = review.get("item");
        assertThat(item.get("label").asString()).isEqualTo(ReviewContentStates.WITHHELD_LABEL);
        for (var field : new String[] {"title", "url", "container", "path", "parentId"})
            assertThat(item.path(field).isMissingNode() || item.get(field).isNull())
                    .as(field)
                    .isTrue();
        assertThat(review.get("status").asString()).isNotBlank();
        assertThat(review.get("createdAt").asString()).isNotBlank();
    }

    private record TeamWork(Scenario scenario, UUID team, long teamItem) {}

    /** A team project with one item that the developer's team submits, and the item row its reviews key on. */
    private TeamWork teamWork() {
        return teamWork(developer);
    }

    private TeamWork teamWork(long member) {
        UUID board = rows.team(ws, member);
        long teamItem = jdbc.sql("INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (:ws, :team, 'team.board', now()) RETURNING id")
                .param("ws", ws)
                .param("team", board)
                .query(Long.class)
                .single();
        var item = new Item();
        item.setWorkspaceId(ws);
        item.setKind(new ItemKind("team.board"));
        item.setSourceId(teamItem);
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        items.saveAndFlush(item);
        return new TeamWork(new Scenario(scm.workspace(), scm.account(), scm.practice(), item), board, teamItem);
    }

    private UUID version(TeamWork work, int number) {
        return version(work, number, developer);
    }

    private UUID version(TeamWork work, int number, long submitter) {
        UUID version = UUID.randomUUID();
        jdbc.sql("INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (:id, :ws, :item, :number, :account,"
                        + " now() - interval '1 day', gen_random_uuid(), 'AVAILABLE', now() + interval '30 days')")
                .param("id", version)
                .param("ws", ws)
                .param("item", work.teamItem())
                .param("number", number)
                .param("account", submitter)
                .update();
        return version;
    }

    private Result submitted(TeamWork work, UUID version) {
        return submitted(work, version.toString());
    }

    /** A closed team review of {@code version}; one open result per practice and item, so each earlier one ended. */
    private Result submitted(TeamWork work, String version) {
        return submitted(work, version, at);
    }

    private Result submitted(TeamWork work, String version, Instant recordedAt) {
        var result = data.result(work.scenario(), ResultOutcome.NOT_MET, recordedAt, recordedAt, version);
        markSubmitted(result.getReviewId(), work.team());
        jdbc.sql("UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = :id")
                .param("id", result.getId())
                .update();
        return result;
    }

    private void markSubmitted(UUID review, UUID teamId) {
        rows.audience(review, "SUBMITTED_VERSION", ReviewAudience.TEAM, teamId);
    }

    private void end(UUID version) {
        jdbc.sql("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = :id")
                .param("id", version)
                .update();
    }

    /** A linked identity of {@code account}, which a restriction can name. */
    private Linked link(long account) {
        long provider = jdbc.sql("INSERT INTO identity_provider(type, server_url) VALUES ('GITLAB', :url) RETURNING id")
                .param("url", "https://review-source.example.test")
                .query(Long.class)
                .single();
        String subject = "submitter-" + account;
        jdbc.sql("INSERT INTO identity(account_id, provider_id, provider_user_key, linked_via)"
                        + " VALUES (:account, :provider, :subject, 'MANUAL')")
                .param("account", account)
                .param("provider", provider)
                .param("subject", subject)
                .update();
        return new Linked(provider, subject);
    }

    private record Linked(long provider, String subject) {}

    private UUID restrict(Linked identity) {
        return databaseTestUtils.erase(identity.provider(), identity.subject(), "");
    }

    private void lift(UUID restriction) {
        jdbc.sql("DELETE FROM identity_restriction WHERE id = :id")
                .param("id", restriction)
                .update();
    }

    private void withheldAfterMerge(Result result) {
        withheldAfterMerge(result, at);
    }

    private void withheldAfterMerge(Result result, Instant createdAt) {
        jdbc.sql(
                        "INSERT INTO"
                                + " feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,stop_reason,created_at)"
                                + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK','WITHHELD','ITEM_MERGED',:at)")
                .param("id", UUID.randomUUID())
                .param("ws", ws)
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", developer)
                .param("at", Timestamp.from(createdAt))
                .update();
    }

    private Scenario onMergedPullRequest(Instant reviewedAt) {
        var ref = lookup.work(scm.workspace(), IdentityProviderType.GITHUB, true);
        var pull = pulls.findById(Objects.requireNonNull(ref.sourceId())).orElseThrow();
        pull.setMerged(true);
        pull.setMergedAt(reviewedAt.minusSeconds(30));
        pulls.saveAndFlush(pull);
        var item = items.findByIdAndWorkspaceId(ref.itemId(), ws).orElseThrow();
        return new Scenario(scm.workspace(), scm.account(), scm.practice(), item);
    }

    private static JsonNode row(JsonNode page, UUID id) {
        return StreamSupport.stream(page.get("content").spliterator(), false)
                .filter(review -> review.get("id").asString().equals(id.toString()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no review " + id));
    }

    private static List<String> reviewsOf(JsonNode head) {
        return StreamSupport.stream(head.spliterator(), false)
                .map(job -> job.get("reviewId").asString())
                .toList();
    }

    private static JsonNode byReview(JsonNode head, UUID reviewId) {
        return StreamSupport.stream(head.spliterator(), false)
                .filter(job -> job.get("reviewId").asString().equals(reviewId.toString()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no job of review " + reviewId));
    }

    private static List<String> ids(JsonNode page) {
        return StreamSupport.stream(page.get("content").spliterator(), false)
                .map(review -> review.get("id").asString())
                .toList();
    }

    private JsonNode body(String path) {
        return json.readTree(Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }

    private WebTestClient.ResponseSpec cancel(UUID review) {
        return http.post()
                .uri(root() + "/practices/reviews/" + review + "/cancel")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scm)))
                .exchange();
    }

    private WebTestClient.ResponseSpec get(String path) {
        return get(http, path);
    }

    private WebTestClient.ResponseSpec get(WebTestClient client, String path) {
        return client.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scm)))
                .exchange();
    }

    private String root() {
        return "/workspaces/" + scm.workspace().getWorkspaceSlug();
    }
}
