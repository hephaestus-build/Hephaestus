package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.model.Problem;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.profile.ProfileOverviewRepository;
import de.tum.cit.aet.hephaestus.practices.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Today's result readers serve no result of a team review, to anyone: lists and counts leave it out, and a read or a
 * write by its id answers as for an unknown id (ADR 0167 decision 3). The reader is a workspace owner who is a member of
 * the team and the developer of the result. Each case keeps its control, a result of a review from before the audience
 * columns, which reads as before.
 */
class TeamReviewResultReadersIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResultRepository results;

    @Autowired
    private ProblemRepository problems;

    @Autowired
    private ProfileOverviewRepository profile;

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
    private Problem teamProblem;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        developer = Objects.requireNonNull(scm.account().getId());
        rows = new TeamReviewRows(jdbc);
        team = rows.team(ws, developer);
        var at = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(3600);
        shown = data.result(scm, ResultOutcome.NOT_MET, at);
        teamWork = data.onOtherWork(scm);
        ofTeam = data.result(teamWork, ResultOutcome.NOT_MET, at.minusSeconds(60), at.plusSeconds(60));
        rows.readBy(ofTeam.getReviewId(), team);
        teamProblem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(ws, ofTeam.getId())
                .getFirst();
    }

    @Test
    void shouldListAndCountNoResultOrProblemOfATeamReview() {
        assertThat(body("/practices/reviews/results?size=100"))
                .contains(shown.getId().toString())
                .doesNotContain(ofTeam.getId().toString());
        assertThat(body("/practices/reviews/problems?openOnly=false&size=100"))
                .contains(shown.getId().toString())
                .doesNotContain(ofTeam.getId().toString(), teamProblem.getId().toString());
        for (var list : List.of("/practices/reviews/results?", "/practices/reviews/problems?openOnly=false&")) {
            total(list + "reviewId=" + ofTeam.getReviewId(), 0);
            total(list + "reviewId=" + shown.getReviewId(), 1);
        }
    }

    @Test
    void shouldAnswerAResultOrProblemOfATeamReviewByIdAsUnknown() {
        readsAsUnknown("/practices/reviews/results/%s", ofTeam.getId());
        readsAsUnknown("/practices/reviews/results/%s/marks", ofTeam.getId());
        readsAsUnknown("/practices/reviews/problems/%s", teamProblem.getId());
        readsAsUnknown("/practices/results/%s", ofTeam.getId());
        get("/practices/reviews/results/" + shown.getId()).expectStatus().isOk().expectBody(Void.class);
        get("/practices/results/" + shown.getId()).expectStatus().isOk().expectBody(Void.class);
    }

    @Test
    void shouldChangeNoMarkOfATeamResult() {
        var mark = data.mark(ofTeam, ResultMarkKind.INCORRECT, developer);

        mark(HttpMethod.POST, ofTeam.getId(), "", Map.of("kind", "ACCEPTED", "reason", "Intentional tradeoff"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        mark(HttpMethod.DELETE, ofTeam.getId(), "/" + mark.getId(), Map.of("reason", "Corrected"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        mark(HttpMethod.POST, shown.getId(), "", Map.of("kind", "ACCEPTED", "reason", "Intentional tradeoff"))
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        assertThat(jdbc.sql("SELECT kind || ':' || (removed_at IS NULL) FROM result_mark WHERE result_id = :id")
                        .param("id", ofTeam.getId())
                        .query(String.class)
                        .list())
                .containsExactly("INCORRECT:true");
    }

    @Test
    void shouldShowNoTeamReviewInALineage() {
        var lineage = "/practices/reviews/lineage?kind=";
        get(lineage + "REVIEW&reviewId=" + ofTeam.getReviewId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        get(lineage + "RESULT&resultId=" + ofTeam.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        get(lineage + "PROBLEM&problemId=" + teamProblem.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(body(lineage + "ITEM&itemId=" + teamWork.item().getId()))
                .doesNotContain(ofTeam.getReviewId().toString(), ofTeam.getId().toString());
        assertThat(body(lineage + "RESULT&resultId=" + shown.getId()))
                .contains(shown.getReviewId().toString());
    }

    @Test
    void shouldShowTheDeveloperNoResultOrReviewOfATeamReview() {
        assertThat(body("/practices/results?size=100"))
                .contains(shown.getId().toString())
                .doesNotContain(ofTeam.getId().toString());
        assertThat(body("/practice-profile/reviews?size=100"))
                .contains(shown.getReviewId().toString())
                .doesNotContain(ofTeam.getReviewId().toString());
        readsAsUnknown("/practice-profile/reviews/%s", ofTeam.getReviewId());
        readsAsUnknown("/practices/items/" + teamWork.item().getId() + "/own-trace?reviewId=%s", ofTeam.getReviewId());
    }

    @Test
    void shouldReadNoTeamResultIntoStandingsTheProfileOrTheWorkspaceCohort() {
        assertThat(results.forDevelopersSince(ws, List.of(developer), Instant.EPOCH, false, false))
                .extracting(row -> row.id())
                .contains(shown.getId())
                .doesNotContain(ofTeam.getId());
        assertThat(results.placesOnWork(ws, developer, List.of(shown.getReviewId(), ofTeam.getReviewId())))
                .containsOnlyKeys(shown.getReviewId());
        assertThat(results.findLatestShownOfDeveloper(ws, developer))
                .as("a team result is newer")
                .map(Result::getId)
                .contains(shown.getId());
        var older = data.result(
                data.onOtherWork(scm),
                ResultOutcome.NOT_MET,
                shown.getRecordedAt().minusSeconds(600));
        rows.readBy(older.getReviewId(), team);
        assertThat(profile.firstOpportunities(ws, developer))
                .as("a team result is older")
                .singleElement()
                .satisfies(first -> assertThat(first.getRecordedAt()).isEqualTo(shown.getRecordedAt()));

        var onlyInTeams = data.member(ws);
        long other = Objects.requireNonNull(onlyInTeams.getId());
        var theirs = data.result(
                new Scenario(scm.workspace(), onlyInTeams, scm.practice(), teamWork.item()),
                ResultOutcome.NOT_MET,
                Instant.now().minusSeconds(60));
        rows.readBy(theirs.getReviewId(), team);
        assertThat(results.developersSince(ws, Instant.EPOCH))
                .contains(developer)
                .doesNotContain(other);
    }

    @Test
    void shouldShowNoTeamReviewAsTheActiveReview() {
        Review active = data.activeReview(scm, developer, ReviewStatus.QUEUED, Instant.now(), developer);
        assertThat(profile.activeReview(ws, developer))
                .map(ProfileOverviewRepository.ActiveReview::getReviewId)
                .contains(active.getId());

        rows.readBy(active.getId(), team);

        assertThat(profile.activeReview(ws, developer)).isEmpty();
    }

    /** A team row's id reads as an unknown id does: the same status and the same body, but for the id and request. */
    private void readsAsUnknown(String path, UUID teamId) {
        UUID unknown = UUID.randomUUID();
        String ofTeam = notFound(path.formatted(teamId)).replace(teamId.toString(), "ID");
        String ofNothing = notFound(path.formatted(unknown)).replace(unknown.toString(), "ID");
        assertThat(ofTeam).as(path).isEqualTo(ofNothing);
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

    private void total(String path, int total) {
        get(path).expectStatus().isOk().expectBody().jsonPath("$.totalElements").isEqualTo(total);
    }

    private WebTestClient.ResponseSpec mark(HttpMethod method, UUID result, String suffix, Map<String, String> body) {
        return http.method(method)
                .uri(root() + "/practices/reviews/results/" + result + "/marks" + suffix)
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
}
