package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.integration.core.item.Item;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.review.schedule.ReviewBatchScopeQuery;
import de.tum.cit.aet.hephaestus.practices.review.schedule.ReviewBatchService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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

    private Scenario scm;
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
        teamItem = Objects.requireNonNull(items.saveAndFlush(item).getId());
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
        long unknown = ThreadLocalRandom.current().nextLong(1_000_000_000L, 2_000_000_000L);
        UUID review = UUID.randomUUID();
        for (var path : new String[] {
            "/practices/items/%d/facts",
            "/practices/items/%d/trace",
            "/practices/items/%d/own-trace?reviewId=" + review,
            "/practices/items/%d/reviews"
        }) {
            var ofTeam = exchange(path.formatted(teamItem), teamItem);
            var ofNothing = exchange(path.formatted(unknown), unknown);
            assertThat(ofTeam).as(path).isEqualTo(ofNothing);
        }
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
