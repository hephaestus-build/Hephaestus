package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class WorkspaceOverviewIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient client;

    @Autowired
    private ReviewIntegrationData reviews;

    @Autowired
    private Clock clock;

    @Test
    void firstReviewIncludesAnotherMembersWork() {
        var scenario = reviews.scenario();
        var admin = persistUser("overview-second-admin");
        workspaceMembershipService.createMembership(
                scenario.workspace(), accountId(admin), Membership.WorkspaceRole.ADMIN);
        reviews.operationalResult(scenario, ResultOutcome.MET, clock.instant().minusSeconds(120));

        client.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/overview")
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(admin)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.firstReviewAvailable")
                .isEqualTo(true);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/overview", "/overview/attention", "/practices/reviews/overview", "/practices/reviews/queue",
                "/practices/reviews/timing", "/connections/catalog", "/llm/usage", "/notices"
            })
    void refusesMembersAndAdminsFromOtherWorkspaces(String path) {
        var owner = persistUser("overview-owner");
        var member = persistUser("overview-member");
        var otherOwner = persistUser("overview-other-owner");
        var target = createWorkspace("overview-target", "Overview target", "target", AccountType.ORG, owner);
        createWorkspace("overview-other", "Overview other", "other", AccountType.ORG, otherOwner);
        workspaceMembershipService.createMembership(target, accountId(member), Membership.WorkspaceRole.MEMBER);

        client.get()
                .uri("/workspaces/overview-target" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(member)))
                .exchange()
                .expectStatus()
                .isForbidden();
        client.get()
                .uri("/workspaces/overview-target" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(otherOwner)))
                .exchange()
                .expectStatus()
                .isNotFound();
        var response = client.get()
                .uri("/workspaces/overview-target" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isOk();
        if (path.equals("/overview")) {
            response.expectBody()
                    .jsonPath("$.commentDelivery.failed")
                    .isEqualTo(false)
                    .jsonPath("$.commentDelivery.unconfirmed")
                    .isEqualTo(false)
                    .jsonPath("$.firstReviewAvailable")
                    .isEqualTo(false);
        }
    }
}
