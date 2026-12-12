package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.practices.feedback.Feedback;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultHistoryRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The admin feedback readers serve a team review's feedback, and feedback that rests on a team result, to the readers
 * that the content audience guard lets read the team, and to no one else: once the team is removed, lists and counts
 * leave it out, and a read by id answers as for an unknown id (ADR 0167 decision 3). A write stays refused: only the team
 * decides on its feedback. The person routes and the histories that a review job or a conversation reads still serve no
 * team feedback. The tests use a workspace owner before and after joining the team.
 */
class TeamReviewFeedbackReadersIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackBasisRepository bases;

    @Autowired
    private FeedbackQueryRepository queries;

    @Autowired
    private DeliveredWorkFeedbackRepository delivered;

    @Autowired
    private FeedbackHistoryQuery feedbackHistory;

    @Autowired
    private ResultHistoryQuery resultHistory;

    @Autowired
    private ResultHistoryRepository historyRows;

    @Autowired
    private ResultRepository results;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private WebTestClient http;

    private Scenario scm;
    private Scenario teamWork;
    private TeamReviewRows rows;
    private UUID team;
    private long ws;
    private long developer;
    private Result shown;
    private Result ofTeam;
    private UUID shownOnWork;
    private UUID teamOnWork;
    private UUID restsOnTeam;
    private UUID shownPage;
    private UUID teamPage;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        developer = Objects.requireNonNull(scm.account().getId());
        rows = new TeamReviewRows(jdbc);
        team = rows.team(ws, Objects.requireNonNull(data.member(ws).getId()));
        var at = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(3600);
        shown = data.result(scm, ResultOutcome.NOT_MET, at);
        teamWork = data.onOtherWork(scm);
        ofTeam = data.result(teamWork, ResultOutcome.NOT_MET, at.plusSeconds(60));
        rows.readBy(ofTeam.getReviewId(), team);
        shownOnWork = rows.feedback(shown.getReviewId(), shown, "ON_WORK", "DELIVERED", null, true);
        rows.postedCopy(shown, shownOnWork);
        teamOnWork = rows.feedback(ofTeam.getReviewId(), ofTeam, "ON_WORK", "DELIVERED", null, true);
        rows.postedCopy(ofTeam, teamOnWork);
        // The readers' own team filter, behind the basis trigger: feedback of a shown review resting on a team result.
        restsOnTeam = rows.feedbackAcrossTheBoundary(shown.getReviewId(), ofTeam, "ON_WORK", "DELIVERED", null, true);
        shownPage = rows.feedback(shown.getReviewId(), shown, "PRACTICE_PAGE", "READY", null, false);
        teamPage = rows.feedback(ofTeam.getReviewId(), ofTeam, "PRACTICE_PAGE", "READY", null, false);
        rows.feedback(shown.getReviewId(), shown, "CONVERSATION", "WITHHELD", "WORKSPACE_DELIVERY_PAUSED", false);
        rows.feedback(ofTeam.getReviewId(), ofTeam, "CONVERSATION", "WITHHELD", "VOLUME_CAPPED", false);
    }

    @Test
    void shouldListAndCountATeamReviewsFeedbackOnlyForTeamMembers() {
        assertThat(body("/practices/reviews/feedback?size=100"))
                .contains(shownOnWork.toString())
                .doesNotContain(teamOnWork.toString(), teamPage.toString(), restsOnTeam.toString());
        get("/practices/reviews/feedback?reviewId=" + ofTeam.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
        assertThat(body("/practices/reviews/feedback/reasons"))
                .contains("WORKSPACE_DELIVERY_PAUSED")
                .doesNotContain("VOLUME_CAPPED");

        rows.join(ws, team, developer);
        assertThat(body("/practices/reviews/feedback?size=100"))
                .contains(shownOnWork.toString(), teamOnWork.toString(), teamPage.toString(), restsOnTeam.toString());
        get("/practices/reviews/feedback?reviewId=" + ofTeam.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(3);
        assertThat(body("/practices/reviews/feedback/reasons")).contains("WORKSPACE_DELIVERY_PAUSED", "VOLUME_CAPPED");
    }

    @Test
    void shouldListAndCountNoFeedbackOfARemovedTeamsReviewOrOnItsResult() {
        removeTeam();
        assertThat(body("/practices/reviews/feedback?size=100"))
                .contains(shownOnWork.toString(), shownPage.toString())
                .doesNotContain(teamOnWork.toString(), teamPage.toString(), restsOnTeam.toString());
        get("/practices/reviews/feedback?reviewId=" + ofTeam.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
        assertThat(body("/practices/reviews/feedback/reasons"))
                .contains("WORKSPACE_DELIVERY_PAUSED")
                .doesNotContain("VOLUME_CAPPED");
    }

    @Test
    void shouldShowATeamReviewsFeedbackByIdOnlyToTeamMembers() {
        readsAsUnknown("/practices/reviews/feedback/%s", teamOnWork);
        readsAsUnknown("/practices/reviews/feedback/%s", restsOnTeam);
        readsAsUnknown("/practices/reviews/feedback/%s/decisions", teamOnWork);
        readsAsUnknown("/practices/reviews/%s/feedback-checks", ofTeam.getReviewId());

        rows.join(ws, team, developer);
        for (var path : List.of(
                "/practices/reviews/feedback/" + teamOnWork,
                "/practices/reviews/feedback/" + restsOnTeam,
                "/practices/reviews/feedback/" + teamOnWork + "/decisions",
                "/practices/reviews/" + ofTeam.getReviewId() + "/feedback-checks"))
            get(path).expectStatus().isOk().expectBody(Void.class);
        readsAsUnknown("/practices/feedback/%s/response", teamOnWork);
    }

    @Test
    void shouldAnswerFeedbackOfARemovedTeamsReviewByIdAsUnknown() {
        removeTeam();
        readsAsUnknown("/practices/reviews/feedback/%s", teamOnWork);
        readsAsUnknown("/practices/reviews/feedback/%s", restsOnTeam);
        readsAsUnknown("/practices/reviews/feedback/%s/decisions", teamOnWork);
        readsAsUnknown("/practices/reviews/%s/feedback-checks", ofTeam.getReviewId());
        readsAsUnknown("/practices/feedback/%s/response", teamOnWork);
        get("/practices/reviews/feedback/" + shownOnWork).expectStatus().isOk().expectBody(Void.class);
        get("/practices/feedback/" + shownOnWork + "/response")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldWriteNothingForFeedbackOfATeamReview() {
        rows.join(ws, team, developer);
        writesAsUnknown(HttpMethod.POST, "/practices/reviews/feedback/%s/decisions", Map.of("action", "WITHDRAW"));
        writesAsUnknown(HttpMethod.POST, "/practices/reviews/feedback/%s/retry", Map.of());
        writesAsUnknown(HttpMethod.POST, "/practices/reviews/feedback/%s/recheck", Map.of());
        writesAsUnknown(HttpMethod.PUT, "/practices/feedback/%s/response", Map.of("resolution", "ADDRESSED"));
        writesAsUnknown(HttpMethod.DELETE, "/practices/feedback/%s/response", Map.of());

        for (var table : List.of("feedback_decision", "feedback_response"))
            assertThat(jdbc.sql("SELECT count(*) FROM " + table + " WHERE feedback_id = :id")
                            .param("id", teamOnWork)
                            .query(Long.class)
                            .single())
                    .as(table)
                    .isZero();
    }

    @Test
    void shouldShowTheAddresseeNoFeedbackOfATeamReviewOnTheirPagesOrTheWork() {
        assertThat(feedback.findReadablePracticePage(ws, List.of(developer)))
                .extracting(Feedback::getId)
                .contains(shownPage)
                .doesNotContain(teamPage);
        assertThat(feedback.findLatestPracticePage(ws, developer, scm.practice().getSlug()))
                .as("the newer team card is no review job's previous card")
                .extracting(Feedback::getId)
                .containsExactly(shownPage);
        assertThat(delivered.findDelivered(ws, developer, teamWork.item().getId()))
                .isEmpty();
        assertThat(delivered.findDelivered(ws, developer, scm.item().getId()))
                .extracting(row -> row.id())
                .contains(shownOnWork)
                .doesNotContain(restsOnTeam);

        jdbc.sql("UPDATE review SET origin = 'EVENT', requested_by_id = NULL WHERE id IN (:ids)")
                .param("ids", List.of(shown.getReviewId(), ofTeam.getReviewId()))
                .update();
        assertThat(bases.findLaterOpportunities(
                        ws,
                        new Long[] {developer},
                        new Long[] {scm.practice().getId()},
                        Instant.EPOCH,
                        Instant.now().plusSeconds(60)))
                .extracting(Result::getId)
                .contains(shown.getId())
                .doesNotContain(ofTeam.getId());
    }

    @Test
    void shouldGiveAJobOrAConversationNoFeedbackOrResultOfATeamReview() {
        assertThat(feedbackHistory.deliveredOnWork(ws, teamWork.item().getId(), developer, UUID.randomUUID(), 50))
                .isEmpty();
        assertThat(feedbackHistory.deliveredOnWork(ws, scm.item().getId(), developer, UUID.randomUUID(), 50))
                .extracting(FeedbackHistoryEntry::feedbackId)
                .contains(shownOnWork)
                .doesNotContain(restsOnTeam);
        assertThat(feedbackHistory.forDeveloper(ws, developer, Instant.EPOCH, 50))
                .extracting(FeedbackHistoryEntry::feedbackId)
                .doesNotContain(teamOnWork, teamPage, restsOnTeam);
        assertThat(feedbackHistory.find(ws, teamOnWork, developer)).isEmpty();

        long practice = Objects.requireNonNull(scm.practice().getId());
        assertThat(historyRows.forItem(ws, teamWork.item().getId(), practice, PageRequest.of(0, 10)))
                .isEmpty();
        assertThat(historyRows.forItem(ws, scm.item().getId(), practice, PageRequest.of(0, 10)))
                .extracting(Result::getId)
                .contains(shown.getId());
        assertThat(historyRows.forDeveloper(ws, developer, Instant.EPOCH, PageRequest.of(0, 10)))
                .extracting(Result::getId)
                .contains(shown.getId())
                .doesNotContain(ofTeam.getId());
        assertThat(resultHistory.forItem(ws, teamWork.item().getId(), practice, 10))
                .isEmpty();
        assertThat(resultHistory.find(ws, ofTeam.getId(), developer, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isEmpty();
        assertThat(resultHistory
                        .findAll(
                                ws,
                                List.of(shown.getId(), ofTeam.getId()),
                                developer,
                                SourceUsePurpose.CONVERSATIONAL_MENTORING)
                        .keySet())
                .doesNotContain(ofTeam.getId());
        assertThat(queries.findPageSupport(ws, developer, practice, Instant.EPOCH, ResultMarkKind.INCORRECT))
                .extracting(Result::getId)
                .contains(shown.getId())
                .doesNotContain(ofTeam.getId());

        var onlyInTeams = data.member(ws);
        long other = Objects.requireNonNull(onlyInTeams.getId());
        var theirs = data.result(
                new Scenario(scm.workspace(), onlyInTeams, scm.practice(), teamWork.item()),
                ResultOutcome.NOT_MET,
                Instant.now().minusSeconds(60));
        rows.readBy(theirs.getReviewId(), team);
        assertThat(results.existsShownOfDeveloperBetween(ws, other, Instant.EPOCH, Instant.now()))
                .isFalse();
        assertThat(results.existsShownOfDeveloperBetween(ws, developer, Instant.EPOCH, Instant.now()))
                .isTrue();
        assertThat(resultHistory.recordedBetween(ws, other, Instant.EPOCH, Instant.now()))
                .isFalse();
    }

    /** A team row's id reads as an unknown id does: the same status and the same body, but for the id and request. */
    private void readsAsUnknown(String path, UUID teamId) {
        UUID unknown = UUID.randomUUID();
        String ofTeam = notFound(path.formatted(teamId)).replace(teamId.toString(), "ID");
        String ofNothing = notFound(path.formatted(unknown)).replace(unknown.toString(), "ID");
        assertThat(ofTeam).as(path).isEqualTo(ofNothing);
    }

    /** A write to a team row's id answers as one to an unknown id: the same status and body, but for the id. */
    private void writesAsUnknown(HttpMethod method, String path, Map<String, String> body) {
        UUID unknown = UUID.randomUUID();
        var ofTeam = send(method, path.formatted(teamOnWork), body)
                .expectBody(String.class)
                .returnResult();
        var ofNothing = send(method, path.formatted(unknown), body)
                .expectBody(String.class)
                .returnResult();
        assertThat(ofTeam.getStatus()).as(path).isEqualTo(ofNothing.getStatus());
        assertThat(ofTeam.getStatus().is2xxSuccessful()).as(path).isFalse();
        assertThat(withoutRequest(ofTeam.getResponseBody(), teamOnWork))
                .as(path)
                .isEqualTo(withoutRequest(ofNothing.getResponseBody(), unknown));
    }

    private static String withoutRequest(@Nullable String body, UUID id) {
        return Objects.requireNonNullElse(body, "")
                .replace(id.toString(), "ID")
                .replaceAll("\"requestId\":\"[^\"]*\"", "");
    }

    private String notFound(String path) {
        return Objects.requireNonNull(get(path)
                        .expectStatus()
                        .isNotFound()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .replaceAll("\"requestId\":\"[^\"]*\"", "");
    }

    private String body(String path) {
        return Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, String path, Map<String, String> body) {
        return http.method(method)
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scm)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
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
