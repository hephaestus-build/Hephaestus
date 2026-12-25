package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceController;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectController;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** A reply that writes no synchronous fact never waits for the journal bucket, even while the bucket is unreachable. */
@Tag("integration")
class PrivacyJournalReplyIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private PrivacyJournalObjectStore bucket;

    @Autowired
    private ApplicationContext beans;

    @BeforeEach
    void configureABucket() {
        bucket = OwnJournalBucket.configure(beans);
    }

    @Autowired
    private WebTestClient client;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ReviewIntegrationData reviews;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionRepository connections;

    @Test
    void shouldNotWaitForAnUnreachableBucketOnASettingChange() {
        when(bucket.store(any(), any())).thenReturn(false);
        var accountId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Test account")).getId());
        client.put()
                .uri("/user/public-activity")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId))
                .bodyValue(Map.of("visible", true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.visible")
                .isEqualTo(true);
        verifyNoInteractions(bucket);
    }

    @Test
    void shouldNotWaitForAnUnreachableBucketOnADisagreement() {
        when(bucket.store(any(), any())).thenReturn(false);
        var scenario = reviews.scenario();
        var result = reviews.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        // The response fence admits a developer with a provider identity.
        var developer = persistUser("journal-disagreer");
        ensureMembership(scenario.workspace(), developer, WorkspaceRole.MEMBER);
        var developerId = accountId(developer);
        var delivered = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.workspace().getId())
                .reviewId(result.getReviewId())
                .itemId(scenario.item().getId())
                .developerId(developerId)
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(FeedbackState.DELIVERED)
                .body("Add a focused regression test.")
                .createdAt(Instant.now())
                .deliveredAt(Instant.now())
                .build());

        client.put()
                .uri(
                        "/workspaces/{slug}/practices/feedback/{feedbackId}/response",
                        scenario.workspace().getWorkspaceSlug(),
                        delivered.getId())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + developerId))
                .bodyValue(new FeedbackResponseRequestDTO(
                        null, FeedbackResolution.DISAGREE, "The test already covers this case.", null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .isEqualTo("DISAGREE");
        verifyNoInteractions(bucket);
    }

    @Test
    void shouldNotWaitForAnUnreachableBucketOnACorrection() {
        when(bucket.store(any(), any())).thenReturn(false);
        var scenario = reviews.scenario();
        var result = reviews.operationalResult(scenario, ResultOutcome.NOT_MET, Instant.now());

        client.post()
                .uri(
                        "/workspaces/{slug}/practices/reviews/results/{resultId}/marks",
                        scenario.workspace().getWorkspaceSlug(),
                        result.getId())
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("kind", "INCORRECT", "reason", "The check read the wrong file"))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("INCORRECT");
        verifyNoInteractions(bucket);
    }

    @Test
    void shouldAnswerATeamAndAMemberRemovalOnlyOnceTheirRecoveryRecordIsStored() {
        when(bucket.store(any(), any())).thenReturn(false);
        var owner = persistUser("journal-team-owner");
        var workspace = createWorkspace("journal-teams", "Journal teams", "journal-teams", AccountType.ORG, owner);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = TRUE WHERE id = ?", workspace.getId());
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                workspace.getId());

        long leaver = accountId(owner);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                workspace.getId(),
                team,
                leaver);
        for (int attempt = 0; attempt < 2; attempt++) {
            removeTeam(workspace.getWorkspaceSlug(), leaver, team, "/members/" + leaver)
                    .expectStatus()
                    .isEqualTo(503)
                    .expectBody()
                    .jsonPath("$.type")
                    .value(String.class, type -> assertThat(type).endsWith("#journal-pending"));
        }
        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "removeMember");

        // The first removal and its repeat wait for the same record.
        for (int attempt = 0; attempt < 2; attempt++) {
            removeTeam(workspace.getWorkspaceSlug(), leaver, team, "")
                    .expectStatus()
                    .isEqualTo(503)
                    .expectBody()
                    .jsonPath("$.type")
                    .value((String type) -> assertThat(type).endsWith("#journal-pending"));
        }
        // The repeat changes nothing, so it writes no audit row.
        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "remove");
        assertThat(jdbc.queryForObject(
                        "SELECT removed_at IS NOT NULL FROM project_team WHERE id = ?", Boolean.class, team))
                .isTrue();

        when(bucket.store(any(), any())).thenReturn(true);

        removeTeam(workspace.getWorkspaceSlug(), leaver, team, "")
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "remove");
    }

    /** The answer waits for a limited number of records. A deletion that erased everything must not answer 503. */
    @Test
    void shouldConfirmEveryRecordOfADeletionThatEndsManyConnections() {
        when(bucket.store(any(), any())).thenReturn(true);
        var owner = persistUser("journal-deletion-owner");
        var workspace = createWorkspace("journal-gone", "Journal gone", "journal-gone", AccountType.ORG, owner);
        var live = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.test", 41L, null));
        ConnectionFixtures.reachState(live, ConnectionState.ACTIVE);
        connections.saveAndFlush(live);
        for (int earlier = 0; earlier < 6; earlier++) {
            var removed = new Connection(
                    workspace.getId(),
                    IntegrationKind.SLACK,
                    new SlackConfig("T-gone-" + earlier, "Engineering", null));
            ConnectionFixtures.removeAndKeepData(removed, Instant.now().plus(Duration.ofDays(6)));
            connections.saveAndFlush(removed);
        }

        client.delete()
                .uri("/workspaces/{slug}", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        AuditedRequestCheck.acceptBulk(WorkspaceController.class, "purgeWorkspace", 2);

        assertThat(jdbc.queryForList(
                        "SELECT kind FROM privacy_journal WHERE refs->>'workspaceId' = ? AND shipped_at IS NOT NULL",
                        String.class,
                        workspace.getId().toString()))
                .hasSize(10)
                .contains(
                        "WORKSPACE_DELETION_REQUESTED", "CONNECTION_REMOVED", "CONNECTION_ERASED", "WORKSPACE_PURGED");
    }

    private WebTestClient.ResponseSpec removeTeam(String slug, long accountId, UUID team, String below) {
        return client.delete()
                .uri("/workspaces/{slug}/admin/team-projects/{team}" + below, slug, team)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId))
                .exchange();
    }
}
