package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.ReviewBatchScopeQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.ReviewBatchService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.integration.core.item.Item;
import de.tum.cit.aet.hephaestus.work.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.JsonPathAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Today's item routes show no team's item, and no batch or recurring check reviews one: a team's item is reviewed only
 * for its team (ADR 0167 decisions 1 and 3). A team item's id reads as an unknown id does.
 */
class TeamItemReadersIntegrationTest extends BaseIntegrationTest {

    private static final String TEAM_KIND = "team.board";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ItemRepository items;

    @Autowired
    private ReviewBatchScopeQuery scope;

    @Autowired
    private ReviewBatchService batches;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcClient jdbc;

    private Scenario scm;
    private Item teamWork;
    private long teamItem;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        var item = new Item();
        item.setWorkspaceId(scm.workspace().getId());
        item.setKind(new ItemKind(TEAM_KIND));
        item.setSourceId(ThreadLocalRandom.current().nextLong(1_000_000_000_000L, Long.MAX_VALUE));
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        teamWork = items.saveAndFlush(item);
        teamItem = Objects.requireNonNull(teamWork.getId());
    }

    @Test
    void shouldListNoTeamItem() {
        assertThat(body("/practices/items?size=100"))
                .contains("\"" + scm.item().getId() + "\"")
                .doesNotContain("\"" + teamItem + "\"");
        get("/practices/items?itemKind=" + TEAM_KIND)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
    }

    @Test
    void shouldAnswerATeamItemAsUnknownOnEveryItemRoute() {
        // The reader's team reviewed the team item, and the reader reviewed their own work: each route has a review
        // that it could show.
        var at = Instant.now().minusSeconds(1800);
        var rows = new TeamReviewRows(jdbc);
        // With team mentoring on, so that the routes refuse the team item for its kind and not for the setting.
        rows.teamMentoring(scm.workspace().getId(), true);
        UUID team = rows.team(
                scm.workspace().getId(), Objects.requireNonNull(scm.account().getId()));
        UUID review = data.result(
                        new Scenario(scm.workspace(), scm.account(), scm.practice(), teamWork),
                        ResultOutcome.NOT_MET,
                        at)
                .getReviewId();
        rows.readBy(review, team);
        data.result(scm, ResultOutcome.NOT_MET, at);

        long unknown = ThreadLocalRandom.current().nextLong(1_000_000_000L, 2_000_000_000L);
        for (var path : new String[] {
            "/practices/items/%d/facts", "/practices/items/%d/trace", "/practices/items/%d/own-trace?reviewId=" + review
        }) {
            var ofTeam = exchange(path.formatted(teamItem), teamItem);
            var ofNothing = exchange(path.formatted(unknown), unknown);
            assertThat(ofTeam).as(path).startsWith(HttpStatus.NOT_FOUND + " ").isEqualTo(ofNothing);
        }
        // The team's review is not the reader's own; the reader's own review shows, so the empty page is not vacuous.
        ownReviews(teamItem).isEqualTo(0);
        ownReviews(scm.item().getId()).isEqualTo(1);
        get("/practices/items/" + scm.item().getId() + "/trace")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldSelectNoTeamItemForABatchOrARecurringCheck() {
        assertThat(scope.select(scm.workspace().getId(), TEAM_KIND, null, null, 100))
                .as("a recurring check of a team's kind opens nothing")
                .isEmpty();
        assertThat(scope.select(scm.workspace().getId(), scm.item().getKind().value(), null, null, 100))
                .contains(scm.item().getId());
        assertThatThrownBy(() -> batches.requireKind(TEAM_KIND))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("Choose a reviewable item kind.");
    }

    /**
     * The status and the body, without the request id and the item id it names. Only the id's own path segment is
     * masked: its digits can also occur in the random workspace slug.
     */
    private String exchange(String path, long item) {
        var result = get(path).expectBody(String.class).returnResult();
        return result.getStatus() + " "
                + Objects.requireNonNullElse(result.getResponseBody(), "")
                        .replace("/items/" + item + "/", "/items/ID/")
                        .replaceAll("\"requestId\":\"[^\"]*\"", "");
    }

    private JsonPathAssertions ownReviews(long item) {
        return get("/practices/items/" + item + "/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements");
    }

    private String body(String path) {
        return Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri("/workspaces/" + scm.workspace().getWorkspaceSlug() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scm)))
                .exchange();
    }
}
