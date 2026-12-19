package de.tum.cit.aet.hephaestus.operations.feature;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class FeatureFlagControllerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Nested
    class GetUserFeatures {

        @Test
        @DisplayName("returns 401 when unauthenticated")
        void requiresAuthentication() {
            webTestClient
                    .get()
                    .uri("/user/features")
                    .headers(TestAuthUtils.withCurrentUserOrNone())
                    .exchange()
                    .expectStatus()
                    .isUnauthorized()
                    .expectBody(Void.class);
        }

        @Test
        @WithUser
        void responseContainsAllFlags() {
            webTestClient
                    .get()
                    .uri("/user/features")
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.length()")
                    .isEqualTo(FeatureFlag.values().length)
                    .jsonPath("$.PAGE_EXPERIENCE_METRICS")
                    .exists()
                    .jsonPath("$.PAGE_TOOLS")
                    .isEqualTo(false);
        }
    }
}
