package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.item.Item;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.PracticeModelTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The admin review routes show a team review's content to the readers whom the content audience guard lets read its
 * team, and its metadata only to anyone else; no route shows the content of a review whose submitted version ended (ADR
 * 0167 decision 3; REVIEWS-CONTRACT W1, W5). The reader is a workspace owner outside the team: staff, for whom the
 * aggregates also count the team's results. Once the team is removed, the guard no longer lets staff read it. Each case
 * keeps a person's review as its control.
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

    private Scenario scm;
    private TeamReviewRows rows;
    private UUID team;
    private long ws;
    private long developer;
    private Instant at;
    private Result shown;
    private Result ofTeam;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        developer = Objects.requireNonNull(scm.account().getId());
        rows = new TeamReviewRows(jdbc);
        team = rows.team(ws, Objects.requireNonNull(data.member(ws).getId()));
        at = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(3600);
        shown = data.result(scm, ResultOutcome.NOT_MET, at);
        ofTeam = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.minusSeconds(60), at.plusSeconds(60));
        rows.readBy(ofTeam.getReviewId(), team);
    }

    @Test
    void shouldListATeamReviewInFullForStaffAndAsMetadataOnceTheTeamIsRemoved() {
        var teamRow = row(body("/practices/reviews?size=100"), ofTeam.getReviewId());
        assertShown(teamRow);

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
    void shouldFindATeamReviewByThePracticeOfItsResultsForStaffAndNotOnceTheTeamIsRemoved() {
        var byPractice =
                "/practices/reviews?size=100&practiceSlug=" + scm.practice().getSlug();
        assertThat(ids(body(byPractice)))
                .contains(shown.getReviewId().toString(), ofTeam.getReviewId().toString());

        removeTeam();
        assertThat(ids(body(byPractice)))
                .contains(shown.getReviewId().toString())
                .doesNotContain(ofTeam.getReviewId().toString());
    }

    @Test
    void shouldShowATeamReviewsDetailToStaffAndItsMetadataOnlyOnceTheTeamIsRemoved() {
        assertShown(body("/practices/reviews/" + ofTeam.getReviewId()));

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
    void shouldShowATeamReviewsJobErrorTextToStaffAndNoneOnceTheTeamIsRemoved() {
        for (var review : new Result[] {ofTeam, shown})
            jdbc.sql("UPDATE review_job SET error_message = 'quoted from the work' WHERE id = :id")
                    .param("id", data.job(review))
                    .update();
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
    void shouldLetStaffCancelATeamReviewAndAnswerItAsUnknownOnceTheTeamIsRemoved() {
        var cancelled = data.activeReview(scm, developer, ReviewStatus.QUEUED, Instant.now(), developer);
        rows.readBy(cancelled.getId(), team);
        var active = data.activeReview(scm, developer, ReviewStatus.QUEUED, Instant.now(), developer);
        rows.readBy(active.getId(), team);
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

    @Test
    void shouldNameATeamReviewsQueuedWorkForStaffAndNotOnceTheTeamIsRemoved() {
        var queued = data.queuedReviewOfOnePerson(data.onOtherWork(scm), developer);
        rows.readBy(queued.getId(), team);
        var twin = data.queuedReviewOfOnePerson(scm, developer);
        assertThat(byReview(body("/practices/reviews/queue").get("head"), queued.getId())
                        .get("item")
                        .get("label")
                        .asString())
                .isNotEqualTo(ReviewContentStates.WITHHELD_LABEL);

        removeTeam();
        var head = body("/practices/reviews/queue").get("head");

        var teamJob = byReview(head, queued.getId());
        assertThat(teamJob.get("item").get("label").asString()).isEqualTo(ReviewContentStates.WITHHELD_LABEL);
        assertThat(teamJob.get("item").path("title").isMissingNode()).isTrue();
        assertThat(byReview(head, twin.getId()).get("item").get("label").asString())
                .isNotEqualTo(ReviewContentStates.WITHHELD_LABEL);
    }

    /** The overview counts a team's results and feedback for a reader of the team, and leaves them out otherwise. */
    @Test
    void shouldCountTeamResultsAndFeedbackInTheOverviewOnlyForAReaderOfTheTeam() {
        fixtures.feedback(shown, FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, "Shown feedback");
        fixtures.feedback(ofTeam, FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, "Team feedback");
        data.mark(ofTeam, ResultMarkKind.INCORRECT, developer);
        var from = at.minusSeconds(3600);
        var to = Instant.now().plusSeconds(60);

        for (var reader : List.of(Map.entry(TeamReaders.parameter(Set.of(team)), 2), Map.entry("{}", 1))) {
            String teams = reader.getKey();
            int expected = reader.getValue();
            assertThat(overview.outcomes(ws, from, to, teams))
                    .as(teams)
                    .filteredOn(row -> row.getPracticeId() == null)
                    .singleElement()
                    .satisfies(total -> assertThat(total.getCount()).isEqualTo(expected));
            assertThat(overview.feedback(ws, from, to, teams))
                    .as(teams)
                    .filteredOn(row -> row.getPracticeId() == null)
                    .singleElement()
                    .satisfies(total -> assertThat(total.getCount()).isEqualTo(expected));
            // The empty grouping set always gives one total row, also when it counts no mark.
            assertThat(overview.incorrect(ws, from, to, teams))
                    .as(teams)
                    .filteredOn(row -> row.getPracticeId() == null)
                    .singleElement()
                    .satisfies(total -> assertThat(total.getCount()).isEqualTo(expected - 1));
            assertThat(overview.buckets(ws, from, to, new Long[] {from.getEpochSecond()}, teams))
                    .as(teams)
                    .singleElement()
                    .satisfies(bucket -> {
                        assertThat(bucket.getResults()).isEqualTo(expected);
                        assertThat(bucket.getFeedback()).isEqualTo(expected);
                    });
        }
    }

    /** The overview route asks the guard for the reader: staff count a team's marks until the team is removed. */
    @Test
    void shouldCountATeamResultMarkedIncorrectOnTheOverviewForStaffAndNotOnceTheTeamIsRemoved() {
        data.mark(ofTeam, ResultMarkKind.INCORRECT, developer);
        assertThat(body("/practices/reviews/overview?allTime=true")
                        .get("resultsMarkedIncorrect")
                        .asInt())
                .isOne();

        removeTeam();
        assertThat(body("/practices/reviews/overview?allTime=true")
                        .get("resultsMarkedIncorrect")
                        .asInt())
                .isZero();
    }

    @Test
    void shouldCountTeamFeedbackWithheldAfterMergeOnlyForAReaderOfTheTeam() {
        withheldAfterMerge(shown);
        withheldAfterMerge(ofTeam);
        var from = at.minusSeconds(3600);
        var to = Instant.now().plusSeconds(60);

        assertThat(timing.withheldAfterMerge(ws, from, to, TeamReaders.parameter(Set.of(team))))
                .isEqualTo(2);
        assertThat(timing.withheldAfterMerge(ws, from, to, "{}")).isOne();
    }

    /**
     * The timing route asks the guard for the reader: staff count a team's withheld feedback until the team is removed.
     * Both reviews are on one merged pull request, and the range leaves out the setup's reviews, whose work has no
     * merge facts.
     */
    @Test
    void shouldCountTeamFeedbackWithheldAfterMergeOnTheTimingRouteForStaffAndNotOnceTheTeamIsRemoved() {
        var recent = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(60);
        // One pull request: the fixture names each repository alike, and a workspace monitors a name once.
        var merged = onMergedPullRequest(recent);
        var mine = data.result(merged, ResultOutcome.NOT_MET, recent);
        // One open result per practice and item; the timing route reads reviews and feedback, not results.
        jdbc.sql("UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = :id")
                .param("id", mine.getId())
                .update();
        var theirs = data.result(merged, ResultOutcome.NOT_MET, recent);
        rows.readBy(theirs.getReviewId(), team);
        withheldAfterMerge(mine, recent);
        withheldAfterMerge(theirs, recent);
        var range = "/practices/reviews/timing?from=" + recent.minusSeconds(600) + "&to="
                + Instant.now().plusSeconds(60);

        assertThat(body(range).get("feedbackWithheldAsMerged").asLong()).isEqualTo(2);

        removeTeam();
        assertThat(body(range).get("feedbackWithheldAsMerged").asLong()).isOne();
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

    private void removeTeam() {
        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :team")
                .param("team", team)
                .update();
    }

    private static void assertHidden(JsonNode review) {
        assertThat(review.get("contentState").asString()).isEqualTo("HIDDEN");
        assertWithheld(review);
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
        UUID board = rows.team(ws, developer);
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
        UUID version = UUID.randomUUID();
        jdbc.sql("INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (:id, :ws, :item, :number, :account,"
                        + " now() - interval '1 day', gen_random_uuid(), 'AVAILABLE', now() + interval '30 days')")
                .param("id", version)
                .param("ws", ws)
                .param("item", work.teamItem())
                .param("number", number)
                .param("account", developer)
                .update();
        return version;
    }

    private Result submitted(TeamWork work, UUID version) {
        return submitted(work, version.toString());
    }

    /** A closed team review of {@code version}; one open result per practice and item, so each earlier one ended. */
    private Result submitted(TeamWork work, String version) {
        var result = data.result(work.scenario(), ResultOutcome.NOT_MET, at, at, version);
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

    private void withheldAfterMerge(Result result) {
        withheldAfterMerge(result, at);
    }

    private void withheldAfterMerge(Result result, Instant createdAt) {
        jdbc.sql("INSERT INTO"
                        + " feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,stop_reason,created_at)"
                        + " VALUES(:id,:ws,:review,:item,:developer,'ON_WORK','WITHHELD','ITEM_MERGED',:at)")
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
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scm)))
                .exchange();
    }

    private String root() {
        return "/workspaces/" + scm.workspace().getWorkspaceSlug();
    }

    private void removeTeam() {
        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :team")
                .param("team", team)
                .update();
    }
}
