package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.practices.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.model.PracticeGroup;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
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

    @Autowired
    private PracticeRepository practices;

    @Autowired
    private PracticeGroupRepository groups;

    @Autowired
    private WorkspaceRepository workspaces;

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
    void shouldReportFeedbackOffWhenThePracticeItsGroupOrTheWorkspaceTurnsEveryPracticeOff() {
        var local = data.scenario();
        setRole(local, Membership.WorkspaceRole.ADMIN);
        var practice = practices.findById(local.practice().getId()).orElseThrow();
        practice.setFeedbackMode(FeedbackMode.OFF);
        practice = practices.saveAndFlush(practice);
        expectFeedbackOff(local, true);

        var group = new PracticeGroup();
        group.setWorkspace(local.workspace());
        group.setSlug("health-off");
        group.setName("Health off");
        group.setFeedbackMode(FeedbackMode.OFF);
        group = groups.saveAndFlush(group);
        practice.setFeedbackMode(null);
        practice.setGroup(group);
        practices.saveAndFlush(practice);
        expectFeedbackOff(local, true);

        group.setFeedbackMode(FeedbackMode.AUTOMATIC);
        group = groups.saveAndFlush(group);
        expectFeedbackOff(local, false);

        group.setFeedbackMode(null);
        groups.saveAndFlush(group);
        expectFeedbackOff(local, false);
        var workspace = workspaces.findById(local.workspace().getId()).orElseThrow();
        workspace.getReviewSettings().setDefaultFeedbackMode(FeedbackMode.OFF.name());
        workspaces.saveAndFlush(workspace);
        expectFeedbackOff(local, true);
    }

    @Test
    void shouldRefuseAMemberWithoutAnAdminRole() {
        var local = data.scenario();
        setRole(local, Membership.WorkspaceRole.MEMBER);

        getHealth(local).expectStatus().isForbidden().expectBody(Void.class);
    }

    private void expectFeedbackOff(Scenario scenario, boolean off) {
        var body = getHealth(scenario).expectStatus().isOk().expectBody();
        if (off) {
            body.jsonPath("$.problems[?(@.code == 'FEEDBACK_OFF')].evidence.practicesOff")
                    .isEqualTo(1);
        } else {
            body.jsonPath("$.problems[?(@.code == 'FEEDBACK_OFF')]").isEmpty();
        }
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
