package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.feedback.AbstractFeedbackIntegrationTest;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class PracticePageFeedbackControllerIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Autowired
    WebTestClient client;

    String route() {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/practice-page";
    }

    @Test
    @WithAdminUser
    void shouldReturnAnEmptyPageWithoutInventingEvidenceOrReceipts() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        client.get()
                .uri(route())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .json("[]");
        assertThat(feedback.findById(parent.getId()).orElseThrow().getDeliveredAt())
                .isNull();
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), parent.getId()))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "01", "-1", "abc", "9223372036854775808", "10000000000000000000"})
    @WithAdminUser
    void shouldRejectAnInvalidPracticeFilterBeforeReadingThePage(String value) {
        client.get()
                .uri(route() + "?practiceId=" + value)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldRequireAuthenticationForThePracticePage() {
        client.get().uri(route()).exchange().expectStatus().isUnauthorized().expectBody(Void.class);
    }
}
