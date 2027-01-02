package de.tum.cit.aet.hephaestus.reviews.runs.groupdetail;

import de.tum.cit.aet.hephaestus.learning.practice.PracticeGroup;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class PracticeGroupReviewsControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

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

    @Autowired
    PracticeGroupRepository groups;

    @Test
    void unknownGroupDoesNotExposeUnscopedReviews() {
        data.check(scenario, CheckOutcome.MET, Instant.now());
        get("/practice-groups/foreign-group/reviews")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void emptyGroupReturnsAnEmptyReviewPage() {
        var group = new PracticeGroup();
        group.setWorkspaceId(scenario.workspace().getId());
        group.setSlug("empty-group");
        group.setName("Empty group");
        groups.saveAndFlush(group);
        get("/practice-groups/empty-group/reviews")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
    }
}
