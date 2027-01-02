package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.ReviewBatchScopeQuery;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.ReviewBatchService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The item routes show no board, and no batch or recurring check reviews one: a board is reviewed only on a member's
 * request from the editor. A board's item id reads as an unknown id does.
 */
class BoardItemReadersIntegrationTest extends BaseIntegrationTest {
    private static final Instant FAR = Instant.parse("9999-01-01T00:00:00Z");

    private static final String BOARD_KIND = ItemKind.CAPTURED_BOARD;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ItemRepository items;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private ReviewBatchScopeQuery scope;

    @Autowired
    private ReviewBatchService batches;

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient fixtureRows;

    private Scenario scm;
    private Item boardWork;
    private long boardItem;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        long workspace = Objects.requireNonNull(scm.workspace().getId());
        boardItem = boards.item(scm.workspace(), BoardRows.board(workspace));
        boardWork = WorkFixtures.item(items, workspace, boardItem).orElseThrow();
    }

    @Test
    void shouldListNoBoard() {
        assertThat(body("/practices/items?size=100"))
                .contains("\"" + scm.item().getId() + "\"")
                .doesNotContain("\"" + boardItem + "\"");
        get("/practices/items?itemKind=" + BOARD_KIND)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
    }

    @Test
    void shouldFindTheBoardReviewsForExportAndErasureAfterTheRequesterLeaves(
            @Autowired BoardReviewRequesters requesters) {
        long person = Objects.requireNonNull(scm.account().getId());
        var at = Instant.now().minusSeconds(1800);
        UUID review = requestedBoardReview(person, at);
        data.answered(scm, at, ReviewAudience.PERSONAL);
        assertThat(fixtureRows
                        .sql("UPDATE membership SET left_at=now() WHERE workspace_id=:workspace AND account_id=:person")
                        .param("workspace", scm.workspace().getId())
                        .param("person", person)
                        .update())
                .isOne();
        assertThat(requesters.reviewsOf(person)).containsExactly(review);
    }

    private UUID requestedBoardReview(long person, Instant at) {
        return data.activeReview(
                        new Scenario(scm.workspace(), scm.account(), scm.practice(), boardWork),
                        person,
                        ReviewStatus.QUEUED,
                        at,
                        person,
                        ReviewKind.ITEM,
                        ReviewVersionKind.SUBMITTED_VERSION,
                        ReviewAudience.BOARD)
                .getId();
    }

    @Test
    void shouldAnswerABoardAsUnknownOnEveryItemRoute() {
        // The reader asked for a review of the board and reviewed their own work: each route has a review that it could
        // show.
        var at = Instant.now().minusSeconds(1800);
        long person = Objects.requireNonNull(scm.account().getId());
        UUID review = requestedBoardReview(person, at);
        UUID ordinary = data.answered(scm, at, ReviewAudience.PERSONAL).getId();

        long unknown = ThreadLocalRandom.current().nextLong(1_000_000_000L, 2_000_000_000L);
        for (var path : new String[] {
            "/practices/items/%d/facts",
            "/evaluation/traces/items/%d",
            "/evaluation/traces/items/%d/mine?reviewId=" + review
        }) {
            var ofBoard = exchange(path.formatted(boardItem), boardItem);
            var ofNothing = exchange(path.formatted(unknown), unknown);
            assertThat(ofBoard).as(path).startsWith(HttpStatus.NOT_FOUND + " ").isEqualTo(ofNothing);
        }
        // Only the ordinary review appears, even for the member who asked for both reviews.
        get("/my-reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].reviewId")
                .isEqualTo(ordinary.toString());
        get("/evaluation/traces/items/" + scm.item().getId())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldSelectNoBoardForABatchOrARecurringCheck() {
        for (long item :
                new long[] {boardItem, Objects.requireNonNull(scm.item().getId())})
            fixtureRows
                    .sql("INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)"
                            + " VALUES(gen_random_uuid(),?,?,'opened','v1',now(),'WEBHOOK')")
                    .params(scm.workspace().getId(), item)
                    .update();
        assertThat(scope.select(scm.workspace().getId(), BOARD_KIND, Instant.EPOCH, FAR, 100))
                .as("a recurring check of boards opens nothing")
                .isEmpty();
        assertThat(scope.select(scm.workspace().getId(), scm.item().getKind().value(), Instant.EPOCH, FAR, 100))
                .contains(scm.item().getId());
        assertThatThrownBy(() -> batches.requireKind(BOARD_KIND))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("Choose a reviewable item kind.");
    }

    /**
     * The status and the body, without the request id and the item id it names. Only the id's own path segment is
     * masked: its digits can also occur in the random workspace slug.
     */
    private String exchange(String path, long item) {
        var check = get(path).expectBody(String.class).returnResult();
        return check.getStatus() + " "
                + Objects.requireNonNullElse(check.getResponseBody(), "")
                        .replace("/items/" + item + "/", "/items/ID/")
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

    private WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri("/workspaces/" + scm.workspace().getWorkspaceSlug() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scm)))
                .exchange();
    }
}
