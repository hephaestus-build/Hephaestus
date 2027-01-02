package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class MemberReviewReadinessIntegrationTest extends BaseIntegrationTest {
    @Test
    void shouldGiveOnlyTheReadersBlockerAndTheEventsThatCanStartTheirReview(
            @Autowired ReviewIntegrationData data,
            @Autowired PublishedCriteria published,
            @Autowired AccountRepository accounts,
            @Autowired WebTestClient http) {
        databaseTestUtils.cleanDatabase();
        var scenario = data.scenario();
        long workspace = Objects.requireNonNull(scenario.workspace().getId());
        data.linkToGitHub(scenario);
        published.use(
                workspace,
                PublishedCriteria.InUse.builder()
                        .workflow("opening-a-change")
                        .item("pull_request")
                        .role("author")
                        .events(List.of("opened"))
                        .build());
        var other = data.member(workspace);
        other.setAiChoice(AiChoice.NO_AI);
        other.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(other);

        String path = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/reviews/readiness";
        http.get()
                .uri(path + "?person=" + other.getId())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("Cache-Control", "no-store")
                .expectBody()
                .jsonPath("$.blocker")
                .isEqualTo("NO_MODEL")
                .jsonPath("$.events[0]")
                .isEqualTo("pull_request.opened");
        http.get()
                .uri(path)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + other.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.blocker")
                .isEqualTo("NO_AI");
    }
}
