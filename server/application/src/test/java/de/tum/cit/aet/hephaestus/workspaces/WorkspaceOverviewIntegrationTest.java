package de.tum.cit.aet.hephaestus.workspaces;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class WorkspaceOverviewIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient client;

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
                    .jsonPath("$.reviewActivity.total")
                    .isEqualTo(0)
                    .jsonPath("$.feedbackSent")
                    .isEqualTo(0)
                    .jsonPath("$.firstReviewAvailable")
                    .isEqualTo(false);
        }
    }
}
