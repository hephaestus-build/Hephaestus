package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class ReviewHealthControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private WebTestClient http;

    @Test
    void shouldReturnOnlyTheAdminsWorkspaceProblems() {
        var local = data.scenario();
        var other = data.inAnotherWorkspace(local);
        setRole(local, Membership.WorkspaceRole.ADMIN);
        setRole(other, Membership.WorkspaceRole.ADMIN);
        var held = data.result(other, ResultOutcome.MET, Instant.now().minusSeconds(60), ReviewStatus.QUEUED);
        data.activeJob(held, "QUEUED", AgentRunHold.BUDGET);

        getHealth(local)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.problems[?(@.code == 'QUEUE_HELD_FOR_BUDGET')]")
                .isEmpty();
        getHealth(other)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.problems[?(@.code == 'QUEUE_HELD_FOR_BUDGET')].evidence.heldForBudget")
                .isEqualTo(1);
    }

    @Test
    void shouldRefuseAMemberWithoutAnAdminRole() {
        var local = data.scenario();
        setRole(local, Membership.WorkspaceRole.MEMBER);

        getHealth(local).expectStatus().isForbidden().expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec getHealth(Scenario scenario) {
        return http.get()
                .uri(
                        "/workspaces/{slug}/practices/reviews/health",
                        scenario.workspace().getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    private void setRole(Scenario scenario, Membership.WorkspaceRole role) {
        var id = new Membership.Id(
                scenario.workspace().getId(),
                Objects.requireNonNull(scenario.account().getId()));
        var membership = memberships.findById(id).orElseThrow();
        membership.setRole(role);
        memberships.saveAndFlush(membership);
    }
}
