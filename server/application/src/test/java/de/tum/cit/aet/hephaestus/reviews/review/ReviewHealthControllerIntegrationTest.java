package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

class ReviewHealthControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PracticeRepository practices;

    @Autowired
    private PracticeGroupRepository groups;

    @Test
    void shouldReturnOnlyTheAdminsWorkspaceProblems() {
        var local = data.scenario();
        var other = data.inAnotherWorkspace(local);
        setRole(local, Membership.WorkspaceRole.ADMIN);
        setRole(other, Membership.WorkspaceRole.ADMIN);
        var since = Instant.now().minus(Duration.ofHours(2));
        var job = data.activeJob(data.result(other, ResultOutcome.MET, since, ReviewStatus.QUEUED), "QUEUED");
        jdbc.sql("UPDATE agent_run SET available_at=:at WHERE id=(SELECT run_id FROM review_job WHERE id=:job)")
                .param("at", Timestamp.from(since))
                .param("job", job)
                .update();

        getHealth(local)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.problems[?(@.code == 'QUEUE_STALLED')]")
                .isEmpty();
        getHealth(other)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.problems[?(@.code == 'QUEUE_STALLED')].evidence.waiting")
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
        group.setWorkspaceId(local.workspace().getId());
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
        PracticeSettingsFixtures.defaultMode(local.workspace().getId(), FeedbackMode.OFF.name());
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
